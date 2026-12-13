// Several Microsoft accounts, like Lunar. account.bin stays the ACTIVE account (the JS launcher, the game thread and
// every page read it); accounts.bin ("ODP1" + DPAPI-sealed JSON array, same seal as account.bin) keeps them all.
// account.bin always wins for its own id (it holds the freshest tokens), so the active account can never be lost.
use crate::auth;
use serde_json::Value;
use std::path::Path;

fn id(a: &Value) -> &str { a["profile"]["id"].as_str().unwrap_or("") }

/// Every signed-in account, the active one included (with its account.bin copy).
pub fn list(dir: &Path) -> Vec<Value> {
    let mut all: Vec<Value> = auth::load(&dir.join("accounts.bin")).and_then(|v| v.as_array().cloned()).unwrap_or_default();
    all.retain(|a| !id(a).is_empty());
    if let Some(cur) = active(dir) {
        match all.iter_mut().find(|a| id(a) == id(&cur)) { Some(a) => *a = cur, None => all.insert(0, cur) }
    }
    all
}

pub fn active(dir: &Path) -> Option<Value> { auth::load(&dir.join("account.bin")).filter(|a| !id(a).is_empty()) }

fn save_list(dir: &Path, all: &[Value]) { auth::save(&dir.join("accounts.bin"), Some(&Value::Array(all.to_vec()))); }

/// A new sign-in: kept alongside the others (replacing the same account) and made active.
pub fn add(dir: &Path, acc: &Value) {
    let mut all = list(dir);
    match all.iter_mut().find(|a| id(a) == id(acc)) { Some(a) => *a = acc.clone(), None => all.push(acc.clone()) }
    save_list(dir, &all); // the list first: if we die between the two writes, nothing is lost
    auth::save(&dir.join("account.bin"), Some(acc));
}

/// Makes account `to` active. None if it isn't signed in here.
pub fn switch(dir: &Path, to: &str) -> Option<Value> {
    let all = list(dir);
    let acc = all.iter().find(|a| id(a) == to)?.clone();
    save_list(dir, &all);
    auth::save(&dir.join("account.bin"), Some(&acc));
    Some(acc)
}

/// Signs account `gone` out of Orbit. Returns the active account afterwards (the next one if `gone` was active).
pub fn remove(dir: &Path, gone: &str) -> Option<Value> {
    let mut all = list(dir);
    let was_active = active(dir).is_some_and(|a| id(&a) == gone);
    all.retain(|a| id(a) != gone);
    save_list(dir, &all);
    if was_active {
        let next = all.first().cloned();
        auth::save(&dir.join("account.bin"), next.as_ref());
        next
    } else { active(dir) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;
    fn acc(id: &str, tok: &str) -> Value { json!({ "profile": { "id": id, "name": id.to_uppercase() }, "mc": { "token": tok } }) }
    fn ids(v: &[Value]) -> Vec<&str> { v.iter().map(id).collect() }

    #[test]
    fn store() {
        let d = std::env::temp_dir().join(format!("orbit-accounts-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&d);
        std::fs::create_dir_all(&d).unwrap();
        // an old single-account install: account.bin only, it shows up in the list
        auth::save(&d.join("account.bin"), Some(&acc("a", "t1")));
        assert_eq!(ids(&list(&d)), ["a"]);
        add(&d, &acc("b", "t2"));
        assert_eq!(ids(&list(&d)), ["a", "b"]);
        assert_eq!(id(&active(&d).unwrap()), "b");
        // the active account's fresh tokens (written to account.bin by Play) win over the list's copy
        auth::save(&d.join("account.bin"), Some(&acc("b", "fresh")));
        let a = switch(&d, "a").unwrap();
        assert_eq!(a["mc"]["token"], "t1");
        assert_eq!(list(&d).iter().find(|x| id(x) == "b").unwrap()["mc"]["token"], "fresh");
        assert!(switch(&d, "nope").is_none());
        assert_eq!(id(&active(&d).unwrap()), "a");
        // re-adding the same account replaces it, never duplicates
        add(&d, &acc("a", "t3"));
        assert_eq!(ids(&list(&d)), ["a", "b"]);
        // a list file lost or emptied never loses the active account
        auth::save(&d.join("accounts.bin"), Some(&json!([])));
        assert_eq!(ids(&list(&d)), ["a"]);
        add(&d, &acc("b", "t4"));
        // removing someone else keeps the active one; removing the active one moves to the next
        assert_eq!(id(&remove(&d, "a").unwrap()), "b");
        assert_eq!(ids(&list(&d)), ["b"]);
        assert!(remove(&d, "b").is_none());
        assert!(list(&d).is_empty() && !d.join("account.bin").exists());
        // atomic writes leave no .part files behind
        assert!(std::fs::read_dir(&d).unwrap().flatten().all(|e| !e.file_name().to_string_lossy().ends_with(".part")));
        let _ = std::fs::remove_dir_all(&d);
    }
}
