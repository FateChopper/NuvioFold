//! A second mpv, which only plays sound.

use anyhow::Result;

use super::{Command, Order};
use crate::player::{PlayRequest, Player, State};
use crate::store::Settings;

pub struct Speaker {
    player: Player,
}

impl Speaker {
    pub fn new() -> Result<Self> {
        Ok(Self { player: Player::for_sound()? })
    }

    pub fn tune(&self, settings: &Settings) {
        self.player.tune_sound(settings);
    }

    pub fn play(&mut self, order: &Order) {
        self.player.play(&PlayRequest { url: order.url.clone(), start: order.start, ..PlayRequest::default() });
        self.set_speed(order.speed);
        self.set_volume(order.volume);
    }

    pub fn stop(&mut self) {
        self.player.stop();
    }

    pub fn set_paused(&self, paused: bool) {
        self.player.set_paused(paused);
    }

    pub fn seek(&self, to: f64) {
        self.player.seek(to);
    }

    pub fn set_speed(&self, speed: f64) {
        self.player.set_speed(speed);
    }

    pub fn set_volume(&self, percent: u32) {
        self.player.set_volume(percent);
    }

    pub fn state(&mut self) -> State {
        self.player.state()
    }

    /// The song that a station plays now, when it says so.
    pub fn now_on_air(&self) -> Option<String> {
        self.player.now_on_air()
    }

    /// The lyrics that stand in the file.
    pub fn lyrics(&self) -> Option<String> {
        self.player.lyrics()
    }

    pub fn take_commands(&mut self) -> Vec<Command> {
        Vec::new()
    }
}
