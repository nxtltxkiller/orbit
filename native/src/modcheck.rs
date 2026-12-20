// Keeps the game startable whatever loader / Minecraft version is set (port of src/modcheck.js): mods whose
// "depends" can't be met move to ~/.orbit/mods-held/<mc>/ and come back once they fit. Unknown syntax = compatible.
use crate::mods::{cmp_ver, read_entry};
use serde_json::Value;
use std::collections::HashSet;
use std::path::Path;

fn clean(v: &str) -> &str { v.trim().trim_end_matches('-') }
fn parts(v: &str) -> Vec<String> { clean(v).split(['.', '+', '-']).map(str::to_string).collect() }
fn num(s: &str) -> i64 { s.chars().take_while(char::is_ascii_digit).collect::<String>().parse().unwrap_or(0) }

fn pred(ver: &str, p: &str) -> bool {
    let p = p.trim();
    if p.is_empty() || p == "*" || p == "x" { return true; }
    let op = [">=", "<=", ">", "<", "=", "~", "^"].into_iter().find(|o| p.starts_with(o)).unwrap_or("");
    let want = clean(p[op.len()..].trim());
    if want.is_empty() { return true; }
    let w = parts(want);
    if w.iter().any(|x| x == "x" || x == "*" || x == "X") {
        let v = parts(ver);
        return w.iter().take_while(|x| !matches!(x.as_str(), "x" | "*" | "X")).enumerate().all(|(i, x)| num(x) == v.get(i).map(|s| num(s)).unwrap_or(0));
    }
    let c = cmp_ver(ver, want);
    let v = parts(ver);
    match op {
        ">=" => c >= 0, "<=" => c <= 0, ">" => c > 0, "<" => c < 0,
        "~" => c >= 0 && v.iter().take(2).cloned().collect::<Vec<_>>() == w.iter().take(2).cloned().collect::<Vec<_>>(),
        "^" => { let k = if w[0] == "0" { 2 } else { 1 }; c >= 0 && v.iter().take(k).cloned().collect::<Vec<_>>() == w.iter().take(k).cloned().collect::<Vec<_>>() }
        _ => c == 0,
    }
}

/// A depends value: string (space = AND, "||" = OR) or array of strings (any one).
pub fn satisfies(ver: &str, spec: &Value) -> bool {
    match spec {
        Value::Null => true,
        Value::Array(a) => a.is_empty() || a.iter().any(|s| satisfies(ver, s)),
        Value::String(s) => s.split("||").any(|alt| alt.split_whitespace().all(|p| pred(ver, p))),
        _ => true,
    }
}

pub fn info(f: &Path) -> Option<Value> { serde_json::from_slice(&read_entry(f, "fabric.mod.json")?).ok() }

fn show(v: &Value) -> String { match v { Value::Array(a) => a.iter().filter_map(|x| x.as_str()).collect::<Vec<_>>().join(" or "), Value::String(s) => s.clone(), x => x.to_string() } }

pub fn problem(file: &Path, loader: &str, mc: &str) -> Option<String> {
    let d = info(file)?.get("depends").cloned().unwrap_or(Value::Null);
    if !loader.is_empty() && !satisfies(loader, &d["fabricloader"]) { return Some(format!("needs Fabric loader {}", show(&d["fabricloader"]))); }
    if !mc.is_empty() && !satisfies(mc, &d["minecraft"]) { return Some(format!("needs Minecraft {}", show(&d["minecraft"]))); }
    None
}

fn jars(dir: &Path) -> Vec<String> {
    let mut v: Vec<String> = std::fs::read_dir(dir).into_iter().flatten().flatten().map(|e| e.file_name().to_string_lossy().into_owned())
        .filter(|n| { let l = n.to_lowercase(); l.ends_with(".jar") || l.ends_with(".jar.disabled") }).collect();
    v.sort();
    v
}

/// A path in `dir` for `name` that doesn't exist yet ("name", then "1-name", "2-name"...): backups are never overwritten.
pub fn unique_in(dir: &Path, name: &str) -> std::path::PathBuf {
    (0..10_000).map(|k| dir.join(if k == 0 { name.to_string() } else { format!("{k}-{name}") })).find(|p| !p.exists()).unwrap_or_else(|| dir.join(format!("{}-{name}", std::process::id())))
}
/// Moves `from` into `dir`; an identical copy already held is kept and `from` just removed. Returns where it is now.
fn hold(from: &Path, dir: &Path, name: &str) -> Option<std::path::PathBuf> {
    let same = dir.join(name);
    if std::fs::read(&same).ok().is_some_and(|b| std::fs::read(from).ok() == Some(b)) { return std::fs::remove_file(from).is_ok().then_some(same); }
    let to = unique_in(dir, name);
    std::fs::rename(from, &to).is_ok().then_some(to)
}

/// Moves mods that can't run out of `mods`, and back the ones that now can. (held: (file, why), back: files)
pub fn sync(mods: &Path, held_dir: &Path, loader: &str, mc: &str) -> Result<(Vec<(String, String)>, Vec<String>), String> {
    let (mut held, mut back) = (Vec::new(), Vec::new());
    let ids = |j: &Value| -> Vec<String> { std::iter::once(j["id"].as_str().unwrap_or("").to_string()).chain(j["provides"].as_array().into_iter().flatten().filter_map(|x| x.as_str().map(str::to_string))).collect() };
    // a mod id already in `mods` never comes back twice (two held versions of one mod)
    let mut present: HashSet<String> = jars(mods).iter().filter(|n| !n.to_lowercase().ends_with(".disabled")).filter_map(|n| info(&mods.join(n))).map(|j| j["id"].as_str().unwrap_or("").to_string()).collect();
    for n in jars(held_dir) {
        let j = info(&held_dir.join(&n));
        let id = j.as_ref().and_then(|j| j["id"].as_str()).unwrap_or("").to_string();
        if !id.is_empty() && present.contains(&id) { continue; }
        if problem(&held_dir.join(&n), loader, mc).is_none() && !mods.join(&n).exists() && std::fs::rename(held_dir.join(&n), mods.join(&n)).is_ok() { present.insert(id); back.push(n); }
    }
    let mut held_at = Vec::new();
    for n in jars(mods) {
        if n.to_lowercase().ends_with(".disabled") { continue; }
        if let Some(why) = problem(&mods.join(&n), loader, mc) {
            let _ = std::fs::create_dir_all(held_dir);
            if let Some(at) = hold(&mods.join(&n), held_dir, &n) { held_at.push(at); held.push((n, why)); }
            else { return Err(format!("{n} can't run here ({why}) and could not be moved out of the mods folder. Close anything using it and press Play again.")); }
        }
    }
    let mut gone: HashSet<String> = held_at.iter().filter_map(|f| info(f)).flat_map(|j| ids(&j)).collect();
    // another copy that does fit is still there: nothing is missing
    for n in jars(mods).iter().filter(|n| !n.to_lowercase().ends_with(".disabled")) { if let Some(j) = info(&mods.join(n)) { for i in ids(&j) { gone.remove(&i); } } }
    let mut more = !gone.is_empty();
    while more {
        more = false;
        for n in jars(mods) {
            if n.to_lowercase().ends_with(".disabled") { continue; }
            let Some(j) = info(&mods.join(&n)) else { continue };
            let need = j["depends"].as_object().and_then(|d| d.keys().find(|k| gone.contains(*k)).cloned());
            if let Some(need) = need {
                if hold(&mods.join(&n), held_dir, &n).is_none() { return Err(format!("{n} needs {need}, which was set aside, and could not be moved out of the mods folder.")); }
                held.push((n, format!("needs {need}, which was held")));
                gone.extend(ids(&j));
                more = true;
            }
        }
    }
    back.retain(|b| !held.iter().any(|(h, _)| h == b));
    Ok((held, back))
}

#[cfg(test)]
mod tests {
    use super::satisfies;
    use serde_json::json;
    #[test]
    fn hold_never_overwrites_a_backup() {
        let d = std::env::temp_dir().join(format!("orbit-hold-{}", std::process::id()));
        let (mods, held) = (d.join("mods"), d.join("held"));
        std::fs::create_dir_all(&mods).unwrap(); std::fs::create_dir_all(&held).unwrap();
        std::fs::write(held.join("a.jar"), b"old").unwrap();
        std::fs::write(mods.join("a.jar"), b"new").unwrap();
        let at = super::hold(&mods.join("a.jar"), &held, "a.jar").unwrap();
        assert_eq!(at, held.join("1-a.jar"));
        assert_eq!(std::fs::read(held.join("a.jar")).unwrap(), b"old");
        std::fs::write(mods.join("a.jar"), b"old").unwrap(); // identical copy: kept once
        assert_eq!(super::hold(&mods.join("a.jar"), &held, "a.jar").unwrap(), held.join("a.jar"));
        assert!(!mods.join("a.jar").exists() && !held.join("2-a.jar").exists());
        let _ = std::fs::remove_dir_all(&d);
    }
    #[test]
    fn predicates() {
        let s = |v: &str, p: serde_json::Value| satisfies(v, &p);
        assert!(s("0.19.3", json!(">=0.19.2")) && !s("0.19.1", json!(">=0.19.2")));
        assert!(s("0.19.3", json!([">=0.17.0"])) && s("0.19.3", json!("*")));
        assert!(s("1.21.11", json!("~1.21.11")) && !s("1.21.10", json!("~1.21.11")) && !s("26.3", json!("~1.21.11")));
        assert!(s("1.21.11", json!(">=1.21.6 <=1.21.11")) && !s("1.21.5", json!(">=1.21.6 <=1.21.11")));
        assert!(s("1.21.11", json!("1.21.x")) && !s("26.3", json!("1.21.x")) && !s("1.21.10", json!("1.21.11")));
        assert!(s("1.21.11", json!(["1.21.10", "1.21.11"])) && s("1.21.11", json!(">=1.21.11-")) && s("0.20.1", json!("^0.20.0")) && !s("0.21.0", json!("^0.20.0")));
    }
}

#[cfg(test)]
mod real {
    /// Read-only: which of the user's enabled mods would be held with his current loader. `cargo test -- --ignored`
    #[test]
    #[ignore]
    fn dry_run_real_mods() {
        let home = std::env::var("USERPROFILE").unwrap();
        let mods = std::path::Path::new(&home).join(".orbit\\instance\\mods");
        for n in super::jars(&mods).into_iter().filter(|n| !n.ends_with(".disabled")) {
            if let Some(w) = super::problem(&mods.join(&n), "0.20.1", "1.21.11") { println!("WOULD HOLD {n}: {w}"); }
        }
        println!("checked");
    }
}
