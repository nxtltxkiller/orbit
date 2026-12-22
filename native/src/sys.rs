// The few Windows calls Orbit needs, declared by hand (raw-dylib: no import libraries needed).
use std::ffi::c_void;

#[repr(C)]
struct Blob { cb: u32, pb: *mut u8 }

#[repr(C)]
struct MemStatus { len: u32, load: u32, total: u64, avail: u64, _pf: u64, _apf: u64, _v: u64, _av: u64, _ev: u64 }

#[link(name = "crypt32", kind = "raw-dylib")]
unsafe extern "system" {
    fn CryptProtectData(i: *const Blob, d: *const u16, e: *const Blob, r: *const c_void, p: *const c_void, f: u32, o: *mut Blob) -> i32;
    fn CryptUnprotectData(i: *const Blob, d: *mut *mut u16, e: *const Blob, r: *const c_void, p: *const c_void, f: u32, o: *mut Blob) -> i32;
}
#[link(name = "kernel32", kind = "raw-dylib")]
unsafe extern "system" {
    fn LocalFree(h: *mut c_void) -> *mut c_void;
    fn GlobalMemoryStatusEx(m: *mut MemStatus) -> i32;
    fn SetPriorityClass(h: *mut c_void, class: u32) -> i32;
    fn CreateMutexW(a: *const c_void, own: i32, name: *const u16) -> *mut c_void;
    fn GetLastError() -> u32;
    fn GetLocalTime(t: *mut [u16; 8]);
    fn CreateFileW(name: *const u16, access: u32, share: u32, sa: *const c_void, disp: u32, flags: u32, tmpl: *mut c_void) -> *mut c_void;
    fn DeviceIoControl(h: *mut c_void, code: u32, inb: *const c_void, inl: u32, outb: *mut c_void, outl: u32, ret: *mut u32, ov: *mut c_void) -> i32;
    fn CloseHandle(h: *mut c_void) -> i32;
    fn WaitForSingleObject(h: *mut c_void, ms: u32) -> u32;
    fn ReleaseMutex(h: *mut c_void) -> i32;
}

/// Makes `link` (a new empty folder) a directory junction onto `target`, straight through FSCTL_SET_REPARSE_POINT:
/// no cmd.exe, so no shell parsing of the paths.
pub fn junction(link: &std::path::Path, target: &std::path::Path) -> Result<(), String> {
    use std::os::windows::ffi::OsStrExt;
    let target = std::path::absolute(target).map_err(|e| e.to_string())?;
    let t = target.to_string_lossy();
    let t = t.strip_prefix(r"\\?\").unwrap_or(&t);
    if t.starts_with(r"\\") { return Err("junctions can't point at network paths".into()); }
    let w = |s: &str| s.encode_utf16().collect::<Vec<u16>>();
    let (sub, print) = (w(&format!(r"\??\{t}")), w(t));
    let (sl, pl) = (sub.len() * 2, print.len() * 2);
    let data_len = 8 + sl + 2 + pl + 2;
    if data_len > 16 * 1024 - 8 { return Err("path too long".into()); }
    let mut buf: Vec<u8> = Vec::with_capacity(8 + data_len);
    buf.extend(0xA000_0003u32.to_le_bytes()); // IO_REPARSE_TAG_MOUNT_POINT
    buf.extend((data_len as u16).to_le_bytes()); buf.extend(0u16.to_le_bytes());
    for v in [0, sl, sl + 2, pl] { buf.extend((v as u16).to_le_bytes()); }
    for c in sub.iter().chain([&0]).chain(print.iter()).chain([&0]) { buf.extend(c.to_le_bytes()); }
    std::fs::create_dir(link).map_err(|e| e.to_string())?;
    let name: Vec<u16> = link.as_os_str().encode_wide().chain([0]).collect();
    // GENERIC_WRITE, OPEN_EXISTING, FILE_FLAG_BACKUP_SEMANTICS | FILE_FLAG_OPEN_REPARSE_POINT
    let ok = unsafe {
        let h = CreateFileW(name.as_ptr(), 0x4000_0000, 0, std::ptr::null(), 3, 0x0200_0000 | 0x0020_0000, std::ptr::null_mut());
        if h as isize == -1 { false } else {
            let mut ret = 0u32;
            let r = DeviceIoControl(h, 0x0009_00A4, buf.as_ptr() as _, buf.len() as u32, std::ptr::null_mut(), 0, &mut ret, std::ptr::null_mut());
            CloseHandle(h);
            r != 0
        }
    };
    if !ok { let _ = std::fs::remove_dir(link); return Err(format!("could not make a junction (error {})", unsafe { GetLastError() })); }
    Ok(())
}

/// A machine-wide (per user session) lock shared by every Orbit process, held until dropped. Waits up to 10 s; after
/// that it goes ahead unlocked rather than hang (a crashed holder is released by Windows as "abandoned").
pub struct NamedLock(*mut c_void, bool);
pub fn named_lock(name: &str) -> NamedLock {
    let w: Vec<u16> = format!("Local\\Orbit{name}\0").encode_utf16().collect();
    let h = unsafe { CreateMutexW(std::ptr::null(), 0, w.as_ptr()) };
    if h.is_null() { return NamedLock(h, false); }
    let r = unsafe { WaitForSingleObject(h, 10_000) }; // WAIT_OBJECT_0 = 0, WAIT_ABANDONED = 0x80: both own it
    NamedLock(h, r == 0 || r == 0x80)
}
impl Drop for NamedLock {
    fn drop(&mut self) {
        if self.0.is_null() { return; }
        unsafe { if self.1 { ReleaseMutex(self.0); } CloseHandle(self.0); }
    }
}

const UI_FORBIDDEN: u32 = 1; // CRYPTPROTECT_UI_FORBIDDEN

/// Windows DPAPI, current user, no entropy: the same seal Orbit's node host used ("ODP1" files).
pub fn dpapi(data: &[u8], protect: bool) -> Option<Vec<u8>> {
    let input = Blob { cb: data.len() as u32, pb: data.as_ptr() as *mut u8 };
    let mut out = Blob { cb: 0, pb: std::ptr::null_mut() };
    let null = std::ptr::null();
    let ok = unsafe {
        if protect { CryptProtectData(&input, null as _, null as _, null, null, UI_FORBIDDEN, &mut out) }
        else { CryptUnprotectData(&input, std::ptr::null_mut(), null as _, null, null, UI_FORBIDDEN, &mut out) }
    };
    if ok == 0 || out.pb.is_null() { return None; }
    let v = unsafe { std::slice::from_raw_parts(out.pb, out.cb as usize).to_vec() };
    unsafe { LocalFree(out.pb as _) };
    Some(v)
}

/// (free, total) physical memory in MB.
pub fn mem_mb() -> (u64, u64) {
    let mut m = MemStatus { len: std::mem::size_of::<MemStatus>() as u32, load: 0, total: 0, avail: 0, _pf: 0, _apf: 0, _v: 0, _av: 0, _ev: 0 };
    if unsafe { GlobalMemoryStatusEx(&mut m) } == 0 { return (0, 0); }
    (m.avail / 1048576, m.total / 1048576)
}

pub const NORMAL: u32 = 0x20;
pub const BELOW_NORMAL: u32 = 0x4000;
pub const HIGH: u32 = 0x80;
pub fn priority(child: &std::process::Child, class: u32) {
    use std::os::windows::io::AsRawHandle;
    unsafe { SetPriorityClass(child.as_raw_handle() as _, class) };
}
/// Lets that program bring its window to the front (only the program in front may allow it).
pub fn allow_foreground(pid: u32) { unsafe { AllowSetForegroundWindow(pid) }; }

/// false if another native Orbit already runs (the handle is kept for the process lifetime).
pub fn single_instance() -> bool {
    let name: Vec<u16> = "Local\\OrbitNativeLauncher\0".encode_utf16().collect();
    let h = unsafe { CreateMutexW(std::ptr::null(), 0, name.as_ptr()) };
    let ok = !h.is_null() && unsafe { GetLastError() } != 183; // ERROR_ALREADY_EXISTS
    if ok { INSTANCE.store(h, std::sync::atomic::Ordering::SeqCst); }
    ok
}
static INSTANCE: std::sync::atomic::AtomicPtr<c_void> = std::sync::atomic::AtomicPtr::new(std::ptr::null_mut());
/// The window is gone but the process stays to track a game: let a new Orbit open meanwhile.
pub fn release_instance() {
    let h = INSTANCE.swap(std::ptr::null_mut(), std::sync::atomic::Ordering::SeqCst);
    if !h.is_null() { unsafe { CloseHandle(h) }; }
}

#[link(name = "user32", kind = "raw-dylib")]
unsafe extern "system" {
    fn EnumWindows(cb: unsafe extern "system" fn(*mut c_void, isize) -> i32, l: isize) -> i32;
    fn GetWindowThreadProcessId(h: *mut c_void, pid: *mut u32) -> u32;
    fn IsWindowVisible(h: *mut c_void) -> i32;
    fn AllowSetForegroundWindow(pid: u32) -> i32;
}
/// True once process `pid` has a visible top-level window (Minecraft's game window is up).
pub fn has_window(pid: u32) -> bool {
    unsafe extern "system" fn each(h: *mut c_void, l: isize) -> i32 {
        let st = unsafe { &mut *(l as *mut (u32, bool)) };
        let mut p = 0u32;
        unsafe { GetWindowThreadProcessId(h, &mut p) };
        if p == st.0 && unsafe { IsWindowVisible(h) } != 0 { st.1 = true; return 0; }
        1
    }
    let mut st = (pid, false);
    unsafe { EnumWindows(each, &mut st as *mut _ as isize) };
    st.1
}

/// Local (year, month, day).
pub fn today() -> (i32, u32, u32) {
    let mut t = [0u16; 8];
    unsafe { GetLocalTime(&mut t) };
    (t[0] as i32, t[1] as u32, t[3] as u32)
}

#[cfg(test)]
mod tests {
    #[test]
    fn dpapi_round_trip() {
        let sealed = super::dpapi(b"orbit", true).unwrap();
        assert_eq!(super::dpapi(&sealed, false).unwrap(), b"orbit");
    }
}
