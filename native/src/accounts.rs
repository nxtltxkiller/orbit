// Several Microsoft accounts, like Lunar. account.bin stays the ACTIVE account (the JS launcher, the game thread and
// every page read it); accounts.bin ("ODP1" + DPAPI-sealed JSON, same seal as account.bin) keeps them all:
// { "accounts": [...], "removed": [ids] }. account.bin always wins for its own id (it holds the freshest tokens), so
// the active account is never lost, unless its id was removed: the tombstone is written first, so a crash between the
// two writes of a removal can't bring the removed account back. Every write is atomic (temp + rename).
use crate::auth;
use serde_json::{Value, json};
use std::path::Path;

fn id(a: &Value) -> &str { a["profile"]["id"].as_str().unwrap_or("") }

struct Store { accounts: Vec<Value>, removed: Vec<String> }

fn read(dir: &Path) -> Store {
    let v = auth::load(&dir.join("accounts.bin")).unwrap_or(Value::Null);
    let (accounts, removed) = match &v {
        Value::Array(a) => (a.clone(), vec![]), // the first format: a bare list
        _ => (v["accounts"].as_array().cloned().unwrap_or_default(), v["removed"].as_array().map(|r| r.iter().filter_map(|x| x.as_str().map(str::to_string)).collect()).unwrap_or_default()),
    };
    Store { accounts: accounts.into_iter().filter(|a| !id(a).is_empty()).collect(), removed }
}
fn write(dir: &Path, s: &Store) -> Result<(), String> {
    auth::save(&dir.join("accounts.bin"), Some(&json!({ "accounts": s.accounts, "removed": s.removed })))
}

/// The active account: account.bin, unless that account was removed.
pub fn active(dir: &Path) -> Option<Value> {
    let a = auth::load(&dir.join("account.bin")).filter(|a| !id(a).is_empty())?;
    (!read(dir).removed.iter().any(|r| r == id(&a))).then_some(a)
}

/// Every signed-in account, the active one included (with its account.bin copy).
pub fn list(dir: &Path) -> Vec<Value> {
    let mut all = read(dir).accounts;
    if let Some(cur) = active(dir) {
        match all.iter_mut().find(|a| id(a) == id(&cur)) { Some(a) => *a = cur, None => all.insert(0, cur) }
    }
    all
}

/// A new sign-in: kept alongside the others (replacing the same account) and made active.
pub fn add(dir: &Path, acc: &Value) -> Result<(), String> {
    let mut s = read(dir);
    s.accounts = list(dir);
    match s.accounts.iter_mut().find(|a| id(a) == id(acc)) { Some(a) => *a = acc.clone(), None => s.accounts.push(acc.clone()) }
    s.removed.retain(|r| r != id(acc));
    write(dir, &s)?; // the list first: if we die between the two writes, nothing is lost
    auth::save(&dir.join("account.bin"), Some(acc))
}

/// Makes account `to` active. Ok(None) if it isn't signed in here.
pub fn switch(dir: &Path, to: &str) -> Result<Option<Value>, String> {
    let mut s = read(dir);
    s.accounts = list(dir);
    let Some(acc) = s.accounts.iter().find(|a| id(a) == to).cloned() else { return Ok(None) };
    write(dir, &s)?; // keeps the old active one's fresh tokens in the list
    auth::save(&dir.join("account.bin"), Some(&acc))?;
    Ok(Some(acc))
}

/// Signs account `gone` out of Orbit. Returns the active account afterwards (the next one if `gone` was active).
pub fn remove(dir: &Path, gone: &str) -> Result<Option<Value>, String> {
    let mut s = read(dir);
    s.accounts = list(dir);
    s.accounts.retain(|a| id(a) != gone);
    if !s.removed.iter().any(|r| r == gone) { s.removed.push(gone.to_string()); }
    write(dir, &s)?; // tombstone first: from here on the removed account can't come back
    // account.bin still holds a removed account (this one, or one left by a crash mid-removal): the next one takes over
    let raw = auth::load(&dir.join("account.bin")).map(|a| id(&a).to_string());
    if raw.is_some_and(|r| s.removed.contains(&r)) { auth::save(&dir.join("account.bin"), s.accounts.first())?; }
    Ok(active(dir))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn acc(id: &str, tok: &str) -> Value { json!({ "profile": { "id": id, "name": id.to_uppercase() }, "mc": { "token": tok } }) }
    fn ids(v: &[Value]) -> Vec<&str> { v.iter().map(id).collect() }
    fn tmp(tag: &str) -> std::path::PathBuf {
        let d = std::env::temp_dir().join(format!("orbit-accounts-{tag}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        d
    }

    #[test]
    fn store() {
        let d = tmp("store");
        // an old single-account install: account.bin only, it shows up in the list
        auth::save(&d.join("account.bin"), Some(&acc("a", "t1"))).unwrap();
        assert_eq!(ids(&list(&d)), ["a"]);
        add(&d, &acc("b", "t2")).unwrap();
        assert_eq!(ids(&list(&d)), ["a", "b"]);
        assert_eq!(id(&active(&d).unwrap()), "b");
        // the active account's fresh tokens (written to account.bin by Play) win over the list's copy
        auth::save(&d.join("account.bin"), Some(&acc("b", "fresh"))).unwrap();
        let a = switch(&d, "a").unwrap().unwrap();
        assert_eq!(a["mc"]["token"], "t1");
        assert_eq!(list(&d).iter().find(|x| id(x) == "b").unwrap()["mc"]["token"], "fresh");
        assert!(switch(&d, "nope").unwrap().is_none());
        assert_eq!(id(&active(&d).unwrap()), "a");
        // re-adding the same account replaces it, never duplicates
        add(&d, &acc("a", "t3")).unwrap();
        assert_eq!(ids(&list(&d)), ["a", "b"]);
        // a list file lost or emptied never loses the active account
        auth::save(&d.join("accounts.bin"), Some(&json!([]))).unwrap();
        assert_eq!(ids(&list(&d)), ["a"]);
        add(&d, &acc("b", "t4")).unwrap();
        // removing someone else keeps the active one; removing the active one moves to the next
        assert_eq!(id(&remove(&d, "a").unwrap().unwrap()), "b");
        assert_eq!(ids(&list(&d)), ["b"]);
        assert!(remove(&d, "b").unwrap().is_none());
        assert!(list(&d).is_empty() && !d.join("account.bin").exists());
        // signing a removed account in again brings it back
        add(&d, &acc("a", "t5")).unwrap();
        assert_eq!(ids(&list(&d)), ["a"]);
        // atomic writes leave no .part files behind
        assert!(std::fs::read_dir(&d).unwrap().flatten().all(|e| !e.file_name().to_string_lossy().ends_with(".part")));
        let _ = std::fs::remove_dir_all(&d);
    }

    #[test]
    fn crash_during_remove_of_active() {
        let d = tmp("crash");
        add(&d, &acc("a", "t1")).unwrap();
        add(&d, &acc("b", "t2")).unwrap(); // b active
        // simulate dying after the list (tombstone) write but before account.bin changed
        let mut s = read(&d);
        s.accounts.retain(|x| id(x) != "b");
        s.removed.push("b".into());
        write(&d, &s).unwrap();
        assert_eq!(id(&auth::load(&d.join("account.bin")).unwrap()), "b"); // stale file still there
        assert!(active(&d).is_none()); // but it is not active
        assert_eq!(ids(&list(&d)), ["a"]); // and not resurrected
        // finishing the removal (or any switch) settles it
        assert_eq!(id(&remove(&d, "b").unwrap().unwrap()), "a");
        let _ = std::fs::remove_dir_all(&d);
    }

    #[test]
    fn errors_are_reported() {
        // a directory where the file should be: the write fails and says so
        let d = tmp("err");
        std::fs::create_dir_all(d.join("accounts.bin").join("x")).unwrap();
        assert!(add(&d, &acc("a", "t")).is_err());
        let _ = std::fs::remove_dir_all(&d);
    }
}
