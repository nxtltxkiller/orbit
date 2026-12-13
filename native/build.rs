// Puts Orbit's icon and version info into orbit.exe (Explorer, taskbar, Start menu).
// windres breaks on spaces in paths ("Abdul Ahad"), so it works in a space-free folder.
use std::{fs, path::Path, process::Command};
fn main() {
    println!("cargo:rerun-if-changed=../ui/orbit.ico");
    let dir = Path::new("C:\\ProgramData\\OrbitBuild\\res");
    fs::create_dir_all(dir).unwrap();
    fs::copy("../ui/orbit.ico", dir.join("orbit.ico")).unwrap();
    fs::write(dir.join("orbit.rc"), "1 ICON \"orbit.ico\"\n1 VERSIONINFO\nFILEVERSION 2,0,0,0\nBEGIN\nBLOCK \"StringFileInfo\"\nBEGIN\nBLOCK \"040904b0\"\nBEGIN\nVALUE \"ProductName\", \"Orbit\"\nVALUE \"FileDescription\", \"Orbit\"\nVALUE \"FileVersion\", \"2.0.0\"\nEND\nEND\nBLOCK \"VarFileInfo\"\nBEGIN\nVALUE \"Translation\", 0x409, 1200\nEND\nEND\n").unwrap();
    let ok = Command::new("windres").current_dir(dir).args(["orbit.rc", "-O", "coff", "-o", "orbit-res.o"]).status().map(|s| s.success()).unwrap_or(false);
    if ok { println!("cargo:rustc-link-arg-bins={}", dir.join("orbit-res.o").display()); } else { println!("cargo:warning=windres failed: exe has no icon"); }
}
