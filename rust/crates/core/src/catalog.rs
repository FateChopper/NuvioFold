//! Catalog pages: the rows on Home, search results and browsing.

use std::collections::HashSet;

use crate::addons::{encode_path_segment, resource_url};
use crate::json::{Error, Json, Object, Result, strings};
use crate::text::{not_blank, trimmed};

const MAX_DUPLICATE_PAGES: u32 = 3;

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct MetaPreview {
    pub id: String,
    pub r#type: String,
    pub name: String,
    pub poster: Option<String>,
    pub banner: Option<String>,
    pub logo: Option<String>,
    pub poster_shape: PosterShape,
    pub description: Option<String>,
    pub release_info: Option<String>,
    pub raw_release_date: Option<String>,
    pub imdb_rating: Option<String>,
    pub genres: Vec<String>,
    pub landscape_poster: Option<String>,
    pub runtime: Option<String>,
    pub status: Option<String>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Enum)]
pub enum PosterShape {
    #[default]
    Poster,
    Square,
    Landscape,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct CatalogPage {
    pub items: Vec<MetaPreview>,
    /// How many entries the addon sent, including the ones that were dropped.
    pub raw_item_count: u32,
}

impl CatalogPage {
    pub fn parse(payload: &str, max_items: Option<u32>) -> Result<Self> {
        let json = Json::parse(payload)?;
        let root = json.as_object().ok_or_else(|| Error::new("The catalog is not a JSON object"))?;
        let metas = root.array("metas");
        let max_items = max_items.map_or(usize::MAX, |max| max as usize);
        let mut items = Vec::new();
        let mut seen = HashSet::new();
        for meta in metas.iter().filter_map(Json::as_object) {
            if items.len() >= max_items {
                break;
            }
            if let Some(item) = preview(meta)?
                && seen.insert((item.r#type.clone(), item.id.clone()))
            {
                items.push(item);
            }
        }
        Ok(Self { items, raw_item_count: metas.len() as u32 })
    }
}

fn preview(meta: &Object) -> Result<Option<MetaPreview>> {
    let text = |name: &str| meta.get(name).and_then(Json::text);
    let string = |name: &str| text(name).map(str::to_owned);
    let required = |name: &str| text(name).filter(not_blank).map(str::to_owned);
    let (Some(id), Some(r#type), Some(name)) = (required("id"), required("type"), required("name")) else {
        return Ok(None);
    };
    let landscape_poster = required("landscapePoster");
    Ok(Some(MetaPreview {
        id,
        r#type,
        name,
        poster: string("poster"),
        banner: string("banner").or_else(|| string("background")).or_else(|| landscape_poster.clone()),
        logo: string("logo"),
        poster_shape: match text("posterShape").map(str::to_lowercase).as_deref() {
            Some("square") => PosterShape::Square,
            Some("landscape") => PosterShape::Landscape,
            _ => PosterShape::Poster,
        },
        description: string("description"),
        release_info: string("releaseInfo"),
        raw_release_date: string("released"),
        imdb_rating: string("imdbRating"),
        genres: strings(meta.array("genres"))?,
        landscape_poster,
        runtime: text("runtime").and_then(trimmed).map(str::to_owned),
        status: text("status").and_then(trimmed).map(str::to_owned),
    }))
}

pub fn catalog_url(
    manifest_url: &str,
    r#type: &str,
    catalog_id: &str,
    genre: Option<&str>,
    search: Option<&str>,
    skip: Option<u32>,
) -> String {
    let extra = [
        search.filter(not_blank).map(|search| format!("search={}", encode_path_segment(search))),
        genre.filter(not_blank).map(|genre| format!("genre={}", encode_path_segment(genre))),
        skip.filter(|skip| *skip > 0).map(|skip| format!("skip={skip}")),
    ];
    let extra = extra.into_iter().flatten().collect::<Vec<_>>().join("&");
    resource_url(manifest_url, "catalog", r#type, catalog_id, Some(&extra))
}

/// Where the next page starts, and how many pages in a row brought nothing new.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Record)]
pub struct Pagination {
    pub next_skip: Option<u32>,
    pub duplicate_pages: u32,
}

impl Pagination {
    /// The state after a page of `raw_item_count` entries, requested at `skip`. Some addons repeat
    /// a page, so a few without new items are skipped over before giving up.
    pub fn after_page(self, skip: u32, raw_item_count: u32, loaded_new_items: bool) -> Self {
        if raw_item_count == 0 {
            return Self::default();
        }
        let next_skip = Some(skip.saturating_add(raw_item_count));
        if loaded_new_items {
            return Self { next_skip, duplicate_pages: 0 };
        }
        let duplicate_pages = self.duplicate_pages + 1;
        let next_skip = next_skip.filter(|_| duplicate_pages < MAX_DUPLICATE_PAGES);
        Self { next_skip, duplicate_pages }
    }
}
