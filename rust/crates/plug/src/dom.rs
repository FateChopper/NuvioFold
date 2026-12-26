//! The pages behind `cheerio`. A plugin holds an element by its name, "document:number".

use std::collections::HashMap;

use dom_query::{Document, NodeData, NodeId, NodeRef, Selection};

/// A plugin reads one page after the other, and the oldest go.
const MAX_PAGES: usize = 8;

struct Page {
    name: usize,
    document: Document,
    elements: Vec<NodeId>,
    numbers: HashMap<NodeId, usize>,
}

impl Page {
    fn name_of(&mut self, id: NodeId) -> String {
        let number = *self.numbers.entry(id).or_insert_with(|| {
            self.elements.push(id);
            self.elements.len() - 1
        });
        format!("{}:{number}", self.name)
    }

    fn element(&self, number: usize) -> Option<NodeRef<'_>> {
        self.document.tree.get(self.elements.get(number)?)
    }

    fn names(&mut self, ids: Vec<NodeId>) -> Vec<String> {
        ids.into_iter().map(|id| self.name_of(id)).collect()
    }
}

#[derive(Default)]
pub struct Pages {
    pages: Vec<Page>,
    count: usize,
}

impl Pages {
    pub fn load(&mut self, html: &str) -> String {
        let name = self.count;
        self.count += 1;
        let document = Document::from(html);
        self.pages.push(Page { name, document, elements: Vec::new(), numbers: HashMap::new() });
        if self.pages.len() > MAX_PAGES {
            self.pages.remove(0);
        }
        name.to_string()
    }

    fn page(&mut self, name: &str) -> Option<&mut Page> {
        let name: usize = name.parse().ok()?;
        self.pages.iter_mut().find(|page| page.name == name)
    }

    /// The page of an element, and its number there.
    fn at(&mut self, element: &str) -> Option<(&mut Page, usize)> {
        let (page, number) = element.split_once(':')?;
        Some((self.page(page)?, number.parse().ok()?))
    }

    pub fn select(&mut self, page: &str, selector: &str) -> Vec<String> {
        let Some(page) = self.page(page) else { return Vec::new() };
        let found = page.document.try_select(&understood(selector));
        let ids = found.map(|found| found.nodes().iter().map(|node| node.id).collect());
        page.names(ids.unwrap_or_default())
    }

    pub fn find(&mut self, element: &str, selector: &str) -> Vec<String> {
        let Some((page, number)) = self.at(element) else { return Vec::new() };
        let Some(node) = page.element(number) else { return Vec::new() };
        let found = Selection::from(node).try_select(&understood(selector));
        let ids = found.map(|found| found.nodes().iter().map(|node| node.id).collect());
        page.names(ids.unwrap_or_default())
    }

    /// The words of elements, named with commas between them.
    pub fn text(&mut self, elements: &str) -> String {
        let texts = elements.split(',').filter_map(|element| {
            let (page, number) = self.at(element)?;
            page.element(number).map(|node| words(&node))
        });
        texts.collect::<Vec<_>>().join(" ")
    }

    /// The HTML inside an element, or of the whole page when none is named.
    pub fn html(&mut self, page: &str, element: &str) -> String {
        if element.is_empty() {
            return self.page(page).map(|page| page.document.html().to_string()).unwrap_or_default();
        }
        let Some((page, number)) = self.at(element) else { return String::new() };
        page.element(number).map(|node| node.inner_html().to_string()).unwrap_or_default()
    }

    pub fn attribute(&mut self, element: &str, name: &str) -> Option<String> {
        let (page, number) = self.at(element)?;
        page.element(number)?
            .attr(&name.to_lowercase())
            .map(|value| value.to_string())
            .filter(|value| !value.is_empty())
    }

    /// The element after or before this one.
    pub fn beside(&mut self, element: &str, after: bool) -> Option<String> {
        let (page, number) = self.at(element)?;
        let node = page.element(number)?;
        let id = if after { node.next_element_sibling() } else { node.prev_element_sibling() }?.id;
        Some(page.name_of(id))
    }
}

/// A selector as the engine wants it: the words of `:contains()` in quotes, and jsoup's `:eq()` as its CSS twin.
fn understood(selector: &str) -> String {
    let mut rest = selector;
    let mut out = String::new();
    while let Some(at) = [":contains(", ":eq("].iter().filter_map(|name| rest.find(name)).min() {
        let open = at + rest[at..].find('(').unwrap_or(0) + 1;
        // Up to the bracket that closes this one, since the words can have their own.
        let mut depth = 1;
        let close = rest[open..].char_indices().find(|(_, letter)| {
            depth += i32::from(*letter == '(') - i32::from(*letter == ')');
            depth == 0
        });
        let Some((length, _)) = close else { break };
        let inside = rest[open..open + length].trim();
        out.push_str(&rest[..at]);
        if rest[at..].starts_with(":eq(") {
            let place = inside.parse::<usize>().map_or(0, |place| place + 1);
            out.push_str(&format!(":nth-child({place})"));
        } else {
            let words = inside.trim_matches(|letter| letter == '"' || letter == '\'');
            out.push_str(&format!(":contains({:?})", words));
        }
        rest = &rest[open + length + 1..];
    }
    out + rest
}

/// The words of an element as a reader sees them: one space between them, also where a new line begins.
fn words(node: &NodeRef) -> String {
    const LINES: &[&str] = &[
        "address",
        "article",
        "aside",
        "blockquote",
        "br",
        "dd",
        "div",
        "dl",
        "dt",
        "figcaption",
        "figure",
        "footer",
        "form",
        "h1",
        "h2",
        "h3",
        "h4",
        "h5",
        "h6",
        "header",
        "hr",
        "li",
        "main",
        "nav",
        "ol",
        "p",
        "pre",
        "section",
        "table",
        "tbody",
        "td",
        "tfoot",
        "th",
        "thead",
        "tr",
        "ul",
    ];
    let mut text = String::new();
    // Entered, or left behind.
    let mut waiting = vec![(node.id, false)];
    while let Some((id, left)) = waiting.pop() {
        let Some(node) = node.tree.get(&id) else { continue };
        let line = node.node_name().is_some_and(|name| LINES.contains(&&*name));
        if line {
            text.push(' ');
        }
        if left {
            continue;
        }
        let words = node.query_or(None, |node| match &node.data {
            NodeData::Text { contents } => Some(contents.to_string()),
            _ => None,
        });
        if let Some(words) = words {
            // What a script or style holds is not text.
            let hidden = node.parent().and_then(|parent| parent.node_name());
            if !hidden.is_some_and(|name| ["script", "style"].contains(&&*name)) {
                text.push_str(&words);
            }
            continue;
        }
        if line {
            waiting.push((id, true));
        }
        waiting.extend(node.children_it(true).map(|child| (child.id, false)));
    }
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pages_are_read_like_cheerio_reads_them() {
        let mut pages = Pages::default();
        let page = pages.load(
            "<ul><li class=a><a href='/1'>One  <b>film</b></a></li><li>Two (1999)</li></ul><p>x</p><p>y</p><script>z</script>",
        );
        let items = pages.select(&page, "ul > li");
        assert_eq!(items.len(), 2);
        assert_eq!(pages.text(&items.join(",")), "One film Two (1999)");
        let link = pages.find(&items[0], "a").remove(0);
        assert_eq!(pages.attribute(&link, "HREF").as_deref(), Some("/1"));
        assert_eq!(pages.attribute(&link, "title"), None);
        assert_eq!(pages.beside(&items[0], true), Some(items[1].clone()));
        assert_eq!(pages.beside(&items[0], false), None);
        assert_eq!(pages.html(&page, &items[1]), "Two (1999)");
        for selector in ["li:contains(Two (1999))", "li:contains('Two')", "li:contains(\"Two\")", "li:eq(1)"] {
            assert_eq!(pages.select(&page, selector), [items[1].clone()], "{selector}");
        }
        assert!(pages.select(&page, "li:unknown(").is_empty());
        let body = pages.select(&page, "body");
        assert_eq!(pages.text(&body[0]), "One film Two (1999) x y");
    }

    #[test]
    fn the_oldest_page_goes() {
        let mut pages = Pages::default();
        let first = pages.load("<p>1</p>");
        let element = pages.select(&first, "p").remove(0);
        for _ in 0..MAX_PAGES {
            pages.load("<p>2</p>");
        }
        assert!(pages.select(&first, "p").is_empty() && pages.text(&element).is_empty());
    }
}
