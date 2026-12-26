use std::io::{Read, Write};
use std::net::TcpListener;

use super::*;

/// A page that answers with what it was asked, on this machine.
fn echo() -> String {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let address = format!("http://{}", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        for connection in listener.incoming() {
            let mut connection = connection.unwrap();
            let mut asked = vec![0; 4096];
            let length = connection.read(&mut asked).unwrap();
            let asked = String::from_utf8_lossy(&asked[..length]).into_owned();
            let answer = if asked.starts_with("GET /moved") {
                "HTTP/1.1 302 Found\r\nLocation: /page\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".to_owned()
            } else {
                let (head, body) = asked.split_once("\r\n\r\n").unwrap();
                let body = format!("<b class=\"head\">{}</b><i>{body}</i>", head.replace("\r\n", "|"));
                let length = body.len();
                format!(
                    "HTTP/1.1 200 OK\r\nX-Two: 1\r\nX-Two: 2\r\nConnection: close\r\nContent-Length: {length}\r\n\r\n{body}"
                )
            };
            connection.write_all(answer.as_bytes()).unwrap();
        }
    });
    address
}

async fn answer(code: &str) -> Result<Value> {
    let plugin = Plugin {
        id: "test".into(),
        code: format!("module.exports.getStreams = async function(id, media, season, episode) {{ {code} }}"),
        settings: json!({ "server": "two" }),
        tmdb_key: "key".into(),
    };
    let call = json!({ "tmdbId": "603", "mediaType": "tv", "season": 1, "episode": 2 });
    run(&Web::new().unwrap(), plugin, call, FIND).await
}

#[tokio::test]
async fn a_script_is_told_what_is_wanted() {
    let told = answer("return [id, media, season, episode, SCRAPER_ID, SCRAPER_SETTINGS.server, TMDB_API_KEY]").await;
    assert_eq!(told.unwrap(), json!(["603", "tv", 1, 2, "test", "two", "key"]));
}

#[tokio::test]
async fn results_become_streams() {
    let code = "exports.getStreams = () => Promise.resolve([
        { name: 'A', title: 'B', url: 'https://a.test/1.mp4', quality: '1080p', size: '2 GB',
          headers: { Referer: ' https://a.test/ ', Range: 'bytes=0-', Empty: '' },
          subtitles: [{ url: 'https://a.test/1.srt', language: 'el' }] },
        { title: 'C', url: { url: 'https://a.test/2.mp4' }, size: {} }, { title: 'No address' }, null, 'text'])";
    let plugin = Plugin { code: code.into(), ..Plugin::default() };
    let streams = find(&Web::new().unwrap(), plugin, Wanted::default()).await.unwrap();
    assert_eq!(streams.len(), 2);
    assert_eq!((&streams[0]["name"], &streams[0]["description"]), (&json!("A"), &json!("1080p • 2 GB")));
    assert_eq!(streams[0]["behaviorHints"]["proxyHeaders"]["request"], json!({ "Referer": "https://a.test/" }));
    assert_eq!((&streams[1]["name"], &streams[1]["url"]), (&json!("C"), &json!("https://a.test/2.mp4")));
}

#[tokio::test]
async fn the_web_and_its_pages_can_be_read() {
    let address = echo();
    let code = format!(
        "const answer = await fetch('{address}/page', {{ method: 'post', headers: {{ 'X-Own': 'yes' }}, body: 'été' }});
         const $ = require('cheerio').load(await answer.text());
         const bytes = new Uint8Array(await answer.arrayBuffer());
         const moved = await fetch('{address}/moved'), stays = await fetch('{address}/moved', {{ redirect: 'manual' }});
         const url = new URL('/b?c=d#e', '{address}/a');
         const file = await fetch('file:///etc/passwd');
         return [answer.ok, answer.headers.get('X-Two'), $('i').text(), $('b.head').text(), bytes.length > 100,
             moved.url, stays.status, stays.headers.get('location'), url.pathname + url.search + url.hash, file.status]"
    );
    let told = answer(&code).await.unwrap();
    assert_eq!((&told[0], &told[1], &told[2], &told[4]), (&json!(true), &json!("1, 2"), &json!("été"), &json!(true)));
    let head = told[3].as_str().unwrap().to_lowercase();
    assert!(head.starts_with("post /page") && head.contains("x-own: yes") && head.contains("mozilla/5.0"), "{head}");
    assert_eq!(told[5], json!(format!("{address}/page")));
    assert_eq!((&told[6], &told[7], &told[8]), (&json!(302), &json!("/page"), &json!("/b?c=d#e")));
    assert_eq!(told[9], 0);
}

/// The expected values are from OpenSSL.
#[tokio::test]
async fn ciphers_give_what_others_give() {
    let code = "const C = require('crypto-js');
        const key = C.enc.Utf8.parse('0123456789abcdef'), iv = C.enc.Utf8.parse('fedcba9876543210');
        const closed = C.AES.encrypt('hello', key, { iv, mode: C.mode.CBC });
        const raw = new TextEncoder().encode('0123456789abcdef');
        const web = await crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);
        const gcm = await crypto.subtle.encrypt({ name: 'AES-GCM', iv: new Uint8Array(12) }, web, raw);
        const open = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: new Uint8Array(12) }, web, gcm);
        return [C.MD5('abc').toString(), C.HmacSHA256('abc', 'key').toString(), closed.ciphertext.toString(),
            C.AES.decrypt(closed.toString(), key, { iv }).toString(C.enc.Utf8),
            C.AES.decrypt(C.AES.encrypt('γεια', 'word').toString(), 'word').toString(C.enc.Utf8),
            C.PBKDF2('word', 'salt', { keySize: 4, iterations: 10 }).toString(),
            gcm.byteLength, new TextDecoder().decode(open), atob('aGk='), btoa('hi'), crypto.randomUUID().length]";
    let told = answer(code).await.unwrap();
    assert_eq!(told[0], "900150983cd24fb0d6963f7d28e17f72");
    assert_eq!(told[1], "9c196e32dc0175f86f4b1cb89289d6619de6bee699e4c378e68309ed97a1a6ab");
    assert_eq!(told[2], "7bedceb0655f38941069789f36462091");
    assert_eq!((&told[3], &told[4]), (&json!("hello"), &json!("γεια")));
    assert_eq!(told[5], "221abb55db361c12f1e3332b4c9493cf");
    let rest = told.as_array().unwrap()[6..].to_vec();
    assert_eq!(json!(rest), json!([32, "0123456789abcdef", "hi", "aGk=", 36]));
}

#[tokio::test]
async fn timers_run_and_can_be_stopped() {
    let code = "return await new Promise(done => {
        let count = 0;
        clearTimeout(setTimeout(() => done('wrong'), 1));
        const id = setInterval(() => { if (++count === 3) { clearInterval(id); done(count) } }, 5);
    })";
    assert_eq!(answer(code).await.unwrap(), 3);
}

#[tokio::test]
async fn a_broken_script_says_why() {
    assert!(answer("throw new Error('Oh no')").await.unwrap_err().to_string().contains("Oh no"));
    assert!(answer("return atob('é')").await.is_ok());
    let plugin = Plugin { code: "}".into(), ..Plugin::default() };
    assert!(find(&Web::new().unwrap(), plugin, Wanted::default()).await.is_err());
}

#[tokio::test]
async fn a_script_that_never_ends_is_left() {
    let started = Instant::now();
    let endless = tokio::time::timeout(Duration::from_millis(300), answer("while (true) {}"));
    assert!(endless.await.is_err());
    assert!(started.elapsed() < Duration::from_secs(5));
}

#[tokio::test]
async fn settings_are_asked_for() {
    let web = Web::new().unwrap();
    let code = "module.exports = { onSettings: () => [{ type: 'toggle', key: 'a', label: 'A' }] }";
    let rows = settings(&web, Plugin { code: code.into(), ..Plugin::default() }).await.unwrap();
    assert_eq!(rows, [json!({ "type": "toggle", "key": "a", "label": "A" })]);
    assert!(settings(&web, Plugin::default()).await.unwrap().is_empty());
}
