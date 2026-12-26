//! The pictures on the collections: a still from a well-known title that belongs in each, and on a studio or a network
//! also its logo. They are TMDB's and are loaded from there, so none of them comes with the app.

use std::path::Path;

use anyhow::{Context, Result};
use reqwest::Client;

use crate::art::{self, Picture, Shape};
use crate::pictures::{by_hand, download};

const TMDB: &str = "https://image.tmdb.org/t/p";

#[derive(Debug, Clone, Copy, PartialEq)]
enum Logo {
    None,
    /// What is black in it becomes white, because it lies on a dark picture.
    Dark(&'static str),
    Coloured(&'static str),
}

struct Cover {
    id: &'static str,
    backdrop: &'static str,
    /// IMDb's number of the title, to find another picture when TMDB no longer has this one.
    title: &'static str,
    /// Where to look, from 0 at the left to 1 at the right, on cards that are narrower than the picture.
    focus: f64,
    logo: Logo,
}

const fn cover(id: &'static str, backdrop: &'static str, title: &'static str, focus: f64, logo: Logo) -> Cover {
    Cover { id, backdrop, title, focus, logo }
}

fn find(id: &str) -> Option<&'static Cover> {
    ALL.iter().find(|cover| cover.id == id)
}

/// A link to the wide picture of a collection's folder.
pub fn link(id: &str) -> Option<String> {
    find(id).map(|cover| cover.link(1280))
}

/// Whether the folder's name is on its picture as a logo.
pub fn has_logo(id: &str) -> bool {
    find(id).is_some_and(|cover| cover.logo != Logo::None)
}

impl Cover {
    fn link(&self, width: u32) -> String {
        format!("{TMDB}/w{width}/{}.jpg", self.backdrop)
    }
}

/// The picture of a folder's card, `width` pixels wide. Fails without its logo, so that the card writes the name.
pub async fn load(client: &Client, folder: &Path, id: &str, shape: Shape, width: u32) -> Result<Picture> {
    let cover = find(id).context("There is no such cover")?;
    let (units, high) = shape.size();
    // A tall card shows a part of the picture, which has to be larger then.
    let drawn = (width as f32).max(width as f32 * high / units * 16.0 / 9.0);
    let still = match download(client, folder, &cover.link(if drawn > 780.0 { 1280 } else { 780 })).await {
        Ok(still) => still,
        Err(_) => {
            let other = format!("https://images.metahub.space/background/medium/{}/img", cover.title);
            download(client, folder, &other).await?
        }
    };
    let logo = match cover.logo {
        Logo::None => None,
        Logo::Dark(name) | Logo::Coloured(name) => {
            Some(download(client, folder, &format!("{TMDB}/w500/{name}.png")).await?)
        }
    };
    let whiten = matches!(cover.logo, Logo::Dark(_));
    by_hand(move || art::collection(&still, cover.focus, logo.as_deref(), whiten, shape, width)).await?
}

static ALL: &[Cover] = &[
    // The Batman
    cover("trending-movies", "b0PlSFdDwbyK0cf5RxwDpaOJQvQ", "tt1877830", 0.32, Logo::None),
    // Breaking Bad
    cover("trending-series", "tsRy63Mu5cu8etL1X7ZLyf7UP1M", "tt0903747", 0.72, Logo::None),
    // Furiosa
    cover("trending-new-movies", "raph7qjAGTMXaIjVxt6ZDSXRzUr", "tt12037194", 0.5, Logo::None),
    // Fallout
    cover("trending-new-series", "coaPCIqQBPUZsOnJcWZxhaORcDT", "tt12637874", 0.5, Logo::None),
    // Avatar: The Way of Water
    cover("trending-soon", "8rpDcsfLJypbO6vREc0547VKqEv", "tt1630029", 0.55, Logo::None),
    // Oppenheimer
    cover("trending-best", "fm6KqXpk3M2HVveHwCrBSSBaO0V", "tt15398776", 0.5, Logo::None),
    // Home Alone
    cover("season-christmas-movies", "bCFhGBYSLFSVdZmBZ6sENhMmi2Z", "tt0099785", 0.55, Logo::None),
    // The Polar Express
    cover("season-christmas-family", "vQuIi5iOCN3V6yg7nbP5HUiVnpK", "tt0338348", 0.42, Logo::None),
    // The Holiday
    cover("season-christmas-romance", "9Ebn8atCcGk5OZrx4xmoTobAxoh", "tt0457939", 0.62, Logo::None),
    // It's a Wonderful Life
    cover("season-christmas-classics", "ch3lDc4xQ9MpsNEpnRhvR8PIxxK", "tt0038650", 0.5, Logo::None),
    // Paddington
    cover("season-christmas-together", "wqX1vVZnBWwb0E18kt4epWYL90z", "tt1109624", 0.5, Logo::None),
    // Love Actually
    cover("season-christmas-fire", "xUWf5xX0AnZgAnYXAMk03zTbsef", "tt0314331", 0.5, Logo::None),
    // The Chronicles of Narnia: The Lion, the Witch and the Wardrobe
    cover("season-christmas-magic", "9iRRfMZbnpgHDdKi2lczGGYZXDo", "tt0363771", 0.5, Logo::None),
    // The Notebook
    cover("season-valentine-romance", "qom1SZSENdmHFNZBXbtJAU0WTlC", "tt0332280", 0.45, Logo::None),
    // When Harry Met Sally...
    cover("season-valentine-comedy", "kMeDACpkeCBYhWnkrdQvgCsOIgG", "tt0098635", 0.65, Logo::None),
    // Pride & Prejudice
    cover("season-valentine-drama", "pgEWI7yGYF0mM5Uf1YxSOHsBkJR", "tt0414387", 0.5, Logo::None),
    // Casablanca
    cover("season-valentine-classics", "rrsG3xYrWifoduZtsIZ4ntoDfBY", "tt0034583", 0.55, Logo::None),
    // Parasite
    cover("season-awards-best", "hiKmpZMGZsrkA3cdce8a7Dpos1j", "tt6751668", 0.72, Logo::None),
    // Moonlight
    cover("season-awards-drama", "A9KPbYTQvWsp51Lgz85ukVkFrKf", "tt4975722", 0.52, Logo::None),
    // The Imitation Game
    cover("season-awards-true", "caQp2MhwfrTYGqVr7d9ayn8tqQ7", "tt2084970", 0.5, Logo::None),
    // Free Solo
    cover("season-awards-documentary", "z2uuQasY4gQJ8VDAFki746JWeQJ", "tt7775622", 0.34, Logo::None),
    // Armageddon
    cover("season-blockbusters-action", "sODk4VuMTt8S56zYFOr1Kx8BFqu", "tt0120591", 0.5, Logo::None),
    // The Martian
    cover("season-blockbusters-space", "3dPhs7hUnQLphDFzdkD407VZDYo", "tt3659388", 0.47, Logo::None),
    // Jumanji
    cover("season-blockbusters-family", "pYw10zrqfkdm3yD9JTO6vEGQhKy", "tt0113497", 0.5, Logo::None),
    // Men in Black
    cover("season-blockbusters-laughs", "lrAz6ayKlVBpClucdgXBmVUP6HG", "tt0119654", 0.55, Logo::None),
    // Halloween
    cover("season-halloween-movies", "aRka9neADW1M0Zf9lF8kW2jEgXe", "tt0077651", 0.45, Logo::None),
    // It
    cover("season-halloween-horror", "tcheoA2nPATCm2vvXw2hVQoaEFD", "tt1396484", 0.5, Logo::None),
    // Hocus Pocus
    cover("season-halloween-family", "c4Fl1cWiXcq4uJdOQudQClFjhho", "tt0107120", 0.6, Logo::None),
    // Sleepy Hollow
    cover("season-halloween-mystery", "nVi8CINgtMbWmCQ0XxXgW2H1ZTW", "tt0162661", 0.55, Logo::None),
    // Frankenstein
    cover("season-halloween-classics", "tyGLg0Tw7xZPgnuR2ctjCNgbjlF", "tt0021884", 0.47, Logo::None),
    // Die Hard
    cover("genre-action", "oIwfoUFfWfESn0Y8u8jv9lc8li1", "tt0095016", 0.72, Logo::None),
    // The Hangover
    cover("genre-comedy", "2o0PKGmnSgCGkzoSePNAqse8Ure", "tt1119646", 0.45, Logo::None),
    // Interstellar
    cover("genre-scifi", "pbrkL804c8yAv3zBZR4QPEafpAR", "tt0816692", 0.24, Logo::None),
    // The Silence of the Lambs
    cover("genre-thriller", "mfwq2nMBzArzQ7Y9RKE8SKeeTkg", "tt0102926", 0.67, Logo::None),
    // The Godfather
    cover("genre-drama", "tmU7GeKVybMWFButWEGl2M4GeiP", "tt0068646", 0.5, Logo::None),
    // Spider-Man: Into the Spider-Verse
    cover("genre-animation", "qGQf2OHIkoh89K8XeKQzhxczf96", "tt4633694", 0.47, Logo::None),
    // The Shining
    cover("genre-horror", "AdKA2F1SzYPhSZdEbjH1Zh75UVQ", "tt0081505", 0.5, Logo::None),
    // La La Land
    cover("genre-romance", "qJeU7KM4nT2C1WpOrwPcSDGFUWE", "tt3783958", 0.5, Logo::None),
    // Pirates of the Caribbean: The Curse of the Black Pearl
    cover("genre-adventure", "wW7Wt5bXzPy4VOEE4LTIUDyDgBo", "tt0325980", 0.38, Logo::None),
    // GoodFellas
    cover("genre-crime", "sw7mordbZxgITU877yTpZCud90M", "tt0099685", 0.5, Logo::None),
    // Pan's Labyrinth
    cover("genre-fantasy", "o0IWa75BXyXryNDVqw0xoXZzy1J", "tt0457430", 0.52, Logo::None),
    // Knives Out
    cover("genre-mystery", "4HWAQu28e2yaWrtupFPGFkdNU7V", "tt8946378", 0.5, Logo::None),
    // Paddington 2
    cover("genre-family", "zbdBYpte1Crlfjs8jPVzplOQBpN", "tt4468740", 0.42, Logo::None),
    // March of the Penguins
    cover("genre-documentary", "lPsKI7VR1FJY3w8iEOBZEhWAESc", "tt0428803", 0.42, Logo::None),
    // 1917
    cover("genre-war", "2WgieNR1tGHlpJUsolbVzbUbE1O", "tt8579674", 0.5, Logo::None),
    // Unforgiven
    cover("genre-western", "rvRGFevvZK48onX0PYI1eQLbuJd", "tt0105695", 0.5, Logo::None),
    // The Grand Budapest Hotel
    cover("mood-feel-good", "xHDynIimfsgj0ZOs0j5ma8v1vmM", "tt2278388", 0.47, Logo::None),
    // Baby Driver
    cover("mood-edge", "oVD3ClJBoomSQHtnJPAlMfes8YD", "tt3890160", 0.75, Logo::None),
    // Inception
    cover("mood-mind", "8ZTVqvKDQ8emSGUEMjsS4yHAwrp", "tt1375666", 0.52, Logo::None),
    // Crazy, Stupid, Love.
    cover("mood-date", "d7BzfMl7vtNAtXIBmS8oWzo5pVe", "tt1570728", 0.4, Logo::None),
    // A Quiet Place
    cover("mood-scare", "roYyPiQDQKmIKUEhO912693tSja", "tt6644200", 0.3, Logo::None),
    // Avatar
    cover("mood-epic", "vL5LR6WdxWPjLPFRLe133jXWsh5", "tt0499549", 0.45, Logo::None),
    // Titanic
    cover("mood-cry", "rzdPqYx7Um4FUZeD8wpXqjAUcEm", "tt0120338", 0.5, Logo::None),
    // The Social Network
    cover("mood-true", "2BNKxbq4muNcwTjSDNCYnvr1dM8", "tt1285016", 0.45, Logo::None),
    // Barbie
    cover("decade-2020", "ctMserH8g2SeOAnCw5gFjdQF8mo", "tt1517268", 0.7, Logo::None),
    // Mad Max: Fury Road
    cover("decade-2010", "8yACFuo4OaIiKr9hHFlmPcGalKx", "tt1392190", 0.5, Logo::None),
    // Gladiator
    cover("decade-2000", "3ZVEtQxVPpEp5LNpAULDcxadTU3", "tt0172495", 0.75, Logo::None),
    // Pulp Fiction
    cover("decade-1990", "suaEOtk1N1sgg2MTM7oZd2cfVp3", "tt0110912", 0.5, Logo::None),
    // E.T. the Extra-Terrestrial
    cover("decade-1980", "9Kg322bGsEbmp94LjCCVGz3cpNw", "tt0083866", 0.53, Logo::None),
    // Rocky
    cover("decade-1970", "kK9v1wclQxug6ZUJucD4DTaHgVF", "tt0075148", 0.36, Logo::None),
    // Roman Holiday
    cover("decade-classics", "n0MyuZW9WJBGCYhzhfCI3d4zlRo", "tt0046250", 0.62, Logo::None),
    // Iron Man
    cover("studio-420", "cyecB7godJ6kNHGONFjUyVN9OX5", "tt0371746", 0.72, Logo::Dark("hUzeosd33nzE5MCNsZxCGEKTXaQ")),
    // Finding Nemo
    cover("studio-3", "h3uqFk7sZRJvLZDdLiFB9qwbL07", "tt0266543", 0.55, Logo::Dark("1TjvGVDMYsj6JBxOAkUHpPEwLf7")),
    // Everything Everywhere All at Once
    cover("studio-41077", "ss0Os3uWJfQAENILHZUdX8Tt1OC", "tt6710474", 0.5, Logo::Dark("1ZXsGaFPgrgS6ZZGS37AqD5uU12")),
    // Spirited Away
    cover("studio-10342", "Ab8mkHmkYADjU7wQiOkia9BzGvS", "tt0245429", 0.5, Logo::Dark("uFuxPEZRUcBTEiYIxjHJq62Vr77")),
    // Joker
    cover(
        "studio-174",
        "hO7KbdvGOtDdeg0W4Y5nKEHeDDh",
        "tt7286456",
        0.55,
        Logo::Coloured("zhD3hhtKB5qyv7ZeL4uLpNxgMVU"),
    ),
    // The Lion King
    cover("studio-2", "yDaMQbBfyGzGWKxUsPMxzWVuJlY", "tt0110357", 0.4, Logo::Dark("wdrCwmRnLFJhEoH8GSfymY85KHT")),
    // Jaws
    cover("studio-33", "xgU3KkqiME9pGe5gGCNpUYkoSWg", "tt0073195", 0.5, Logo::Dark("3wwjVpkZtnog6lSKzWDjvw2Yi00")),
    // The Empire Strikes Back
    cover("studio-1", "aJCtkxLLzkk1pECehVjKHA2lBgw", "tt0080684", 0.5, Logo::Dark("tlVSws0RvvtPBwViUyOFAO0vcQS")),
    // Game of Thrones
    cover("network-49", "suopoADq0k8YZr4dQXcU6pToj6s", "tt0944947", 0.5, Logo::Dark("tuomPhY2UtuPTqqFnKMVHvSb724")),
    // Stranger Things
    cover("network-213", "56v2KjBlU4XaOv9rVYEQypROD7P", "tt4574334", 0.42, Logo::Dark("wwemzKWzjKYJFfCeiB57q3r4Bcm")),
    // Severance
    cover("network-2552", "ixgFmf1X59PUZam2qbAfskx2gQr", "tt11280740", 0.52, Logo::Dark("4KAy34EHvRM25Ih8wb82AuGU7zJ")),
    // Star Wars
    cover("franchise-10", "zqkmTXzjkAgXmEWLRsY4UpTWCeo", "tt0076759", 0.78, Logo::None),
    // The Lord of the Rings: The Fellowship of the Ring
    cover("franchise-119", "x2RS3uTcsJJ9IfjNPcgDmukoEcQ", "tt0120737", 0.45, Logo::None),
    // Harry Potter and the Prisoner of Azkaban
    cover("franchise-1241", "obKmfNexgL4ZP5cAmzdL4KbHHYX", "tt0304141", 0.45, Logo::None),
    // Dune
    cover("franchise-726871", "jYEW5xZkZk2WTrdbMGAPFuBqbDc", "tt1160419", 0.5, Logo::None),
    // The Avengers
    cover("franchise-86311", "9BBTo63ANSmhC4e6r62OJFuK2GL", "tt0848228", 0.5, Logo::None),
    // The Dark Knight
    cover("franchise-263", "nMKdUUepR0i5zn0y1T4CsSB5chy", "tt0468569", 0.64, Logo::None),
    // The Matrix Reloaded
    cover("franchise-2344", "pxK1iK6anS6erGg4QePmMKbB1E7", "tt0234215", 0.5, Logo::None),
    // Jurassic Park
    cover("franchise-328", "79bJL9ydAMYVltuNTt4VhxORqIz", "tt0107290", 0.64, Logo::None),
    // Skyfall
    cover("franchise-645", "hoQhlAskVNgLQhArnH7reWP4pUp", "tt1074638", 0.24, Logo::None),
    // John Wick
    cover("franchise-404609", "7dzngS8pLkGJpyeskCFcjPO9qLF", "tt2911666", 0.5, Logo::None),
    // Mission: Impossible - Fallout
    cover("franchise-87359", "aw4FOsWr2FY373nKSxbpNi3fz4F", "tt4912910", 0.55, Logo::None),
    // Fast Five
    cover("franchise-9485", "lvSxooYCRuF3S2kHWXYTrcOtYco", "tt1596343", 0.5, Logo::None),
    // Raiders of the Lost Ark
    cover("franchise-84", "f3XrGXd34Ru7o39LUwWvk5igEV7", "tt0082971", 0.45, Logo::None),
    // Back to the Future
    cover("franchise-264", "5bzPWQ2dFUl2aZKkp7ILJVVkRed", "tt0088763", 0.63, Logo::None),
    // Alien
    cover("franchise-8091", "AmR3JG1VQVxU8TfAvljUhfSFUOx", "tt0078748", 0.5, Logo::None),
    // Toy Story
    cover("franchise-10194", "3Rfvhy1Nl6sSGJwyjb0QiZzZYlB", "tt0114709", 0.57, Logo::None),
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_folder_has_its_own_picture() {
        let folders: Vec<_> = crate::collections::ALL.iter().flat_map(|collection| collection.folders).collect();
        for folder in &folders {
            assert!(folder.art().is_some(), "{} has no picture", folder.id);
        }
        assert_eq!(folders.len(), ALL.len());
        let mut stills: Vec<_> = ALL.iter().map(|cover| cover.backdrop).collect();
        stills.sort_unstable();
        stills.dedup();
        assert_eq!(stills.len(), ALL.len());
    }

    #[test]
    fn studios_and_networks_have_a_logo() {
        for collection in crate::collections::ALL {
            for folder in collection.folders {
                assert_eq!(has_logo(folder.id), collection.id == "studios", "{}", folder.id);
            }
        }
    }
}
