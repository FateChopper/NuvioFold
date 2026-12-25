//! The Nuvio account (being written).
use crate::app::App;
impl App {
    pub fn account_email(&self) -> Option<String> { None }
    pub fn profile_name(&self) -> String { String::new() }
    pub fn sync_note(&self) -> String { String::new() }
    pub fn trakt_name(&self) -> Option<String> { None }
    pub fn sync_now(&mut self, _asked: bool) {}
    pub fn sign_out(&mut self) {}
    pub fn use_trakt(&mut self) {}
    pub fn clear_history(&mut self) { self.store.data.progress.clear(); self.store.data.marks.clear(); }
    pub fn show_account(&mut self) {}
    pub fn type_pin(&mut self, _key: &str) -> bool { false }
    pub fn close_pin(&mut self) {}
    pub fn account_parts(&self) -> (usize, usize) { (0, 0) }
    pub fn stop_signing_in(&mut self) {}
    pub fn use_account_button(&mut self, _index: usize) {}
    pub fn pick_profile(&mut self, _index: usize) {}
}
