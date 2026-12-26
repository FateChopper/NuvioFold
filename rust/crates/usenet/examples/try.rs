//! Finds and opens a release at `dev/usenet.py`: cargo run -p nuvio-usenet --example try -- ENGINE

use nuvio_usenet::{Engine, Indexer, Indexers, Provider, Wanted, engine};

#[tokio::main(flavor = "current_thread")]
async fn main() -> anyhow::Result<()> {
    let client = reqwest::Client::builder().no_proxy().build()?;
    let indexer = Indexer { url: "http://127.0.0.1:7070".into(), key: "good".into(), ..Indexer::default() };
    let wrong = Indexer { key: "bad".into(), ..indexer.clone() };
    let indexers = Indexers::default();
    println!("{:?} {:?}", indexers.check(&client, &indexer).await, indexers.check(&client, &wrong).await);
    let provider = Provider {
        host: "127.0.0.1".into(),
        port: 7071,
        tls: false,
        user: "me".into(),
        password: "secret".into(),
        ..Provider::default()
    };
    println!("{:?}", provider.check().await);
    let wanted = Wanted { title: Some("Hinge".into()), episode: Some((2, 1)), ..Wanted::default() };
    let (found, problems) = indexers.search(&client, &[indexer, wrong], &wanted).await;
    println!("{found:#?} {problems:?}");
    let engine = Engine::new(std::env::args().nth(1).map(Into::into), std::env::temp_dir().join("nuvio-usenet-try"));
    for release in found {
        let wanted = engine::Wanted {
            nzb: release.link,
            servers: vec![provider.address()],
            at_home: true,
            ..engine::Wanted::default()
        };
        match engine.open(&wanted).await {
            Ok(opened) => {
                let video = client.get(&opened.url).send().await?.bytes().await?;
                println!("{} {} has {} bytes", release.name, opened.name, video.len());
            }
            Err(error) => println!("{}: {error}", release.name),
        }
    }
    engine.stop().await;
    Ok(())
}
