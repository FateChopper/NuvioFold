//! What stands on the page with friends: the list for what is open, and the titles beside it.

use std::collections::HashSet;

use slint::Color;

use super::{Act, Line, View};
use crate::PersonRow;
use crate::app::App;
use crate::friends::{self, Person, Snapshot, Watched};
use crate::nuvio::SERVER;

const SHARES: &str = "Films and series you play, and when you're online";

fn heading(title: &str) -> Line {
    Line { row: PersonRow { heading: true, title: title.into(), ..PersonRow::default() }, act: None, picture: None }
}

fn note(text: &str) -> Line {
    Line { row: PersonRow { detail: text.into(), ..PersonRow::default() }, act: None, picture: None }
}

fn action(title: &str, detail: &str, value: &str, act: Act) -> Line {
    let row = PersonRow { title: title.into(), detail: detail.into(), value: value.into(), ..PersonRow::default() };
    Line { row, act: Some(act), picture: None }
}

fn toggle(title: &str, detail: &str, on: bool, act: Act) -> Line {
    let mut line = action(title, detail, "", act);
    (line.row.toggle, line.row.on) = (true, on);
    line
}

fn face(person: &Person, detail: &str, value: &str, act: Act) -> Line {
    let mut line = action(&person.name, detail, value, act);
    line.row.person = true;
    line.row.letter =
        person.name.chars().next().map(|letter| letter.to_uppercase().to_string()).unwrap_or_default().into();
    let colour = person.avatar_color.as_deref().and_then(|text| u32::from_str_radix(text.strip_prefix('#')?, 16).ok());
    line.row.tint = Color::from_argb_encoded(0xff00_0000 | colour.unwrap_or(0x5b_5f_7a));
    line.row.online = person.online();
    line.row.lively = person.latest().is_some_and(Watched::playing);
    // Only from Nuvio itself. Any other address would tell its owner who looks at it.
    let store = format!("{SERVER}/storage/v1/object/");
    line.picture = person.avatar_url.clone().filter(|url| url.starts_with(&store));
    line
}

impl App {
    fn main_lines(&self, known: &Snapshot) -> Vec<Line> {
        let mut lines = Vec::new();
        if !known.invites.is_empty() {
            lines.push(heading("Invites to watch together"));
            lines.extend(known.invites.iter().map(|invite| {
                let what = friends::named(&invite.title, invite.season, invite.episode);
                let act = Act::See(View::Invited(invite.id.clone()));
                face(&invite.from, &format!("Invites you to watch {what}"), "Answer", act)
            }));
        }
        if !known.received.is_empty() || !known.sent.is_empty() {
            lines.push(heading("Friend requests"));
            lines.extend(known.received.iter().map(|person| {
                face(person, "Wants to be friends", "Answer", Act::See(View::Request(person.id.clone())))
            }));
            lines.extend(
                known.sent.iter().map(|person| face(person, "Request sent", "Cancel", Act::Remove(person.id.clone()))),
            );
        }
        lines.push(heading("Friends"));
        if known.friends.is_empty() {
            lines.push(note("No friends yet. Send someone your code to get started."));
        }
        // Whoever watches now stands first, then whoever watched last.
        let mut friends: Vec<_> = known.friends.iter().collect();
        friends.sort_by_key(|friend| (friend.latest().map_or(i64::MAX, |latest| latest.ago), friend.name.clone()));
        lines.extend(
            friends.iter().map(|friend| face(friend, &friend.line(), "", Act::See(View::Friend(friend.id.clone())))),
        );
        lines.push(action("Add a friend", "With their code, or by showing them yours", "Add", Act::See(View::Adding)));
        lines.push(heading("Sharing and privacy"));
        lines.push(toggle("Share what I watch", SHARES, known.me.sharing, Act::Share));
        if known.me.sharing {
            lines.push(action("What friends see", "Take away what they shouldn't", "", Act::See(View::Shared)));
        }
        let key = "Keeps the same friends on another device";
        lines.push(action("Friends key", key, "Show", Act::See(View::Key)));
        lines.push(action(
            "Delete friends profile",
            "Removes you and everything you shared",
            if self.confirm_on(&Act::Leave) { "Press again" } else { "Delete" },
            Act::Leave,
        ));
        if !known.blocked.is_empty() {
            lines.push(heading("Blocked"));
            lines.extend(
                known.blocked.iter().map(|person| face(person, "", "Unblock", Act::Block(person.id.clone(), false))),
            );
        }
        lines
    }

    /// Whether this was pressed once, and has to be pressed again.
    fn confirm_on(&self, act: &Act) -> bool {
        self.confirm && self.people.lines.get(self.row).and_then(|line| line.act.as_ref()) == Some(act)
    }

    /// The lines for what is open, or none when it isn't there any more.
    pub(super) fn friend_lines(&self) -> Option<Vec<Line>> {
        if self.account_email().is_none() {
            return Some(vec![action("Sign in", "Friends need a Nuvio account", "Sign in", Act::SignIn)]);
        }
        if self.friends_key().is_none() {
            if self.people.view == View::Moving {
                return Some(vec![action("Use this key", "Brings your friends to this device", "Start", Act::UseKey)]);
            }
            let there = "If you have friends in the phone app already";
            return Some(vec![
                toggle("Share what I watch", SHARES, self.people.will_share, Act::WillShare),
                action("Get started", "Friends see your profile's name and picture", "Start", Act::Join),
                action("I have a friends key", there, "Type it", Act::See(View::Moving)),
            ]);
        }
        let Some(known) = friends::snapshot() else {
            let problem = self.people.problem.map(|problem| problem.to_string());
            return Some(vec![note(problem.as_deref().unwrap_or("Loading your friends…"))]);
        };
        let find = |list: &[Person], id: &str| list.iter().find(|person| person.id == id).cloned();
        let sure = |act: Act, name: &str| {
            let value = if self.confirm_on(&act) { "Press again" } else { name };
            (value.to_owned(), act)
        };
        Some(match &self.people.view {
            View::Main => self.main_lines(&known),
            View::Friend(id) => {
                let friend = find(&known.friends, id)?;
                let (remove, act_remove) = sure(Act::Remove(id.clone()), "Remove");
                let (block, act_block) = sure(Act::Block(id.clone(), true), "Block");
                let about = "They can't see you, add you or invite you, and aren't told";
                vec![
                    face(&friend, &friend.line(), "", Act::Nothing),
                    action("Remove friend", "You no longer see what the other watches", &remove, act_remove),
                    action("Block", about, &block, act_block),
                ]
            }
            View::Request(id) => {
                let person = find(&known.received, id)?;
                vec![
                    face(&person, "Wants to be friends", "", Act::Nothing),
                    action("Accept", "", "", Act::Answer(id.clone(), true)),
                    action("Decline", "They aren't told", "", Act::Answer(id.clone(), false)),
                ]
            }
            View::Invited(id) => {
                let invite = known.invites.iter().find(|invite| invite.id == *id)?;
                let what = friends::named(&invite.title, invite.season, invite.episode);
                vec![
                    face(&invite.from, &format!("Invites you to watch {what}"), "", Act::Nothing),
                    action(
                        "Join",
                        "Watch it at the same time, each on their own device",
                        "",
                        Act::AnswerInvite(id.clone(), true),
                    ),
                    action("Not now", "", "", Act::AnswerInvite(id.clone(), false)),
                ]
            }
            View::Adding => {
                let mut lines = vec![action("Send a request", "You're friends once they accept", "Send", Act::Send)];
                if !self.tv {
                    lines.push(action(
                        "Copy my invite",
                        "A message with your code, to send to someone",
                        "Copy",
                        Act::CopyInvite,
                    ));
                }
                let (new, act) = sure(Act::NewCode, "Change");
                lines.push(action("Get a new code", "Your old code and its links stop working", &new, act));
                lines
            }
            View::Key => {
                let warning = "Whoever has it can use your friends profile. Use it only on your own devices.";
                let mut lines = vec![note(warning)];
                if !self.tv {
                    lines.push(action("Copy friends key", "", "Copy", Act::CopyKey));
                }
                lines.push(action("Done", "", "Back", Act::See(View::Main)));
                lines
            }
            View::Shared => {
                let mut lines = vec![heading("What friends see")];
                match &self.people.shared {
                    None => lines.push(note(
                        self.people.problem.map(|problem| problem.to_string()).as_deref().unwrap_or("Loading…"),
                    )),
                    Some(shared) if shared.is_empty() => {
                        lines.push(note("Nothing yet. A title appears here after you play it for two minutes."));
                    }
                    Some(shared) => lines.extend(
                        shared
                            .iter()
                            .enumerate()
                            .map(|(at, watched)| action(&watched.name(), &watched.when(), "Remove", Act::Unshare(at))),
                    ),
                }
                lines.push(action("Done", "", "Back", Act::See(View::Main)));
                lines
            }
            View::Guests => {
                let guests = friends::guests();
                let mut lines = vec![heading("Invite to the party")];
                if guests.is_empty() {
                    lines.push(note("None of your friends can be invited to this one."));
                }
                lines.extend(guests.iter().map(|guest| {
                    let (value, act) = match guest.invited {
                        true => ("Invited", Act::Nothing),
                        false => ("Invite", Act::Ask(guest.person.id.clone())),
                    };
                    face(&guest.person, guest.why, value, act)
                }));
                lines
            }
            View::Moving => return None,
        })
    }

    /// Titles beside the list, each with a line under it.
    pub(super) fn friend_titles(&self, known: Option<&Snapshot>) -> (String, String, Vec<(Watched, String)>) {
        let Some(known) = known else {
            let text = if self.friends_key().is_some() {
                ""
            } else {
                "See what your friends are watching, get ideas from it, and invite them to watch together. They can use the phone app, a TV or a computer.\n\nLive TV, files and home servers are never shared."
            };
            return ("Watch with friends".into(), text.into(), Vec::new());
        };
        if let View::Friend(id) = &self.people.view {
            let Some(friend) = known.friends.iter().find(|friend| friend.id == *id) else { return Default::default() };
            let titles: Vec<_> =
                friend.activity.iter().map(|watched| (watched.clone(), watched_line(watched))).collect();
            let text =
                if titles.is_empty() { format!("{} doesn't share anything yet.", friend.name) } else { String::new() };
            return (format!("What {} watches", friend.name), text, titles);
        }
        let data = &self.store.data;
        let seen: HashSet<String> = data.progress.iter().map(|progress| progress.title.id.clone()).collect();
        let titles: Vec<_> = friends::picks(&known.friends, &seen)
            .into_iter()
            .map(|(watched, names)| (watched, friends::who(&names)))
            .collect();
        let text = if titles.is_empty() { "Ideas appear here when friends share what they watch." } else { "" };
        ("Because friends watch".into(), text.into(), titles)
    }
}

fn watched_line(watched: &Watched) -> String {
    let place = match (watched.season, watched.episode) {
        (Some(season), Some(episode)) => format!("S{season} E{episode} · "),
        _ => String::new(),
    };
    format!("{place}{}", if watched.playing() { "now".into() } else { watched.when() })
}
