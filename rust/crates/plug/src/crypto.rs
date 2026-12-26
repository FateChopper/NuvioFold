//! The ciphers behind `crypto.subtle` and CryptoJS. Bytes travel as hex.

use aes::{Aes128, Aes192, Aes256};
use aes_gcm::aead::consts::{U12, U16};
use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{AesGcm, Nonce};
use anyhow::{Context, Result, anyhow, bail, ensure};
use aws_lc_rs::rand::SystemRandom;
use aws_lc_rs::signature::{
    ECDSA_P256_SHA256_ASN1, ECDSA_P256_SHA256_ASN1_SIGNING, EcdsaKeyPair, RSA_PKCS1_2048_8192_SHA256, RSA_PKCS1_SHA256,
    RsaKeyPair, UnparsedPublicKey,
};
use cbc::cipher::block_padding::{NoPadding, Pkcs7};
use cbc::cipher::{BlockDecryptMut, BlockEncryptMut, KeyIvInit};
use hmac::{Hmac, Mac};
use md5::Md5;
use sha1::Sha1;
use sha2::{Digest, Sha256, Sha384, Sha512};

/// More than any site asks for, and no more than a few seconds of work.
const MAX_ROUNDS: u32 = 5_000_000;
const MAX_KEY: usize = 1024;

pub fn hex(bytes: &[u8]) -> String {
    use std::fmt::Write;
    bytes.iter().fold(String::with_capacity(bytes.len() * 2), |mut text, byte| {
        let _ = write!(text, "{byte:02x}");
        text
    })
}

pub fn unhex(text: &str) -> Result<Vec<u8>> {
    let text: String = text.trim().chars().filter(|letter| *letter != ' ').collect();
    let text = text.strip_prefix("0x").unwrap_or(&text);
    let text = if text.len().is_multiple_of(2) { text.to_owned() } else { format!("0{text}") };
    let digit = |byte: u8| char::from(byte).to_digit(16).context("Not hex");
    text.as_bytes().chunks(2).map(|pair| Ok((digit(pair[0])? * 16 + digit(pair[1])?) as u8)).collect()
}

/// The name of a hash or cipher without its dashes, such as SHA256.
fn plain(name: &str) -> String {
    name.to_uppercase().replace(['-', '_', '/', ' '], "")
}

pub fn digest(name: &str, data: &[u8]) -> Result<Vec<u8>> {
    Ok(match plain(name).as_str() {
        "MD5" => Md5::digest(data).to_vec(),
        "SHA1" => Sha1::digest(data).to_vec(),
        "SHA256" => Sha256::digest(data).to_vec(),
        "SHA384" => Sha384::digest(data).to_vec(),
        "SHA512" => Sha512::digest(data).to_vec(),
        other => bail!("Unsupported digest algorithm: {other}"),
    })
}

/// Runs a piece of code with the hash of this name.
macro_rules! with_hash {
    ($name:expr, $hash:ident => $run:expr) => {
        match plain($name).trim_start_matches("HMAC") {
            "MD5" => {
                type $hash = Md5;
                $run
            }
            "SHA1" => {
                type $hash = Sha1;
                $run
            }
            "SHA256" => {
                type $hash = Sha256;
                $run
            }
            "SHA384" => {
                type $hash = Sha384;
                $run
            }
            "SHA512" => {
                type $hash = Sha512;
                $run
            }
            other => bail!("Unsupported HMAC algorithm: {other}"),
        }
    };
}

pub fn hmac(name: &str, key: &[u8], data: &[u8]) -> Result<Vec<u8>> {
    with_hash!(name, Hash => {
        let mut mac = <Hmac<Hash> as Mac>::new_from_slice(key)?;
        mac.update(data);
        Ok(mac.finalize().into_bytes().to_vec())
    })
}

pub fn pbkdf2(password: &[u8], salt: &[u8], rounds: u32, bits: usize, name: &str) -> Result<Vec<u8>> {
    ensure!((1..=MAX_ROUNDS).contains(&rounds), "PBKDF2 can't make {rounds} rounds");
    ensure!(bits > 0 && bits.is_multiple_of(8) && bits / 8 <= MAX_KEY, "PBKDF2 can't make a key of {bits} bits");
    let mut key = vec![0; bits / 8];
    with_hash!(name, Hash => pbkdf2::pbkdf2::<Hmac<Hash>>(password, salt, rounds, &mut key)?);
    Ok(key)
}

/// Runs a piece of code with the AES for a key of this length.
macro_rules! with_aes {
    ($key:expr, $aes:ident => $run:expr) => {
        match $key.len() {
            16 => {
                type $aes = Aes128;
                $run
            }
            24 => {
                type $aes = Aes192;
                $run
            }
            32 => {
                type $aes = Aes256;
                $run
            }
            _ => bail!("AES key must be 16, 24, or 32 bytes"),
        }
    };
}

pub fn aes(encrypt: bool, mode: &str, key: &[u8], iv: &[u8], data: &[u8]) -> Result<Vec<u8>> {
    let mode = plain(mode);
    let padded = !mode.contains("NOPADDING");
    let wrong = |_| anyhow!("The data doesn't fit the key or the padding");
    let whole = || {
        ensure!(data.len().is_multiple_of(16), "Without padding the data has to fill its blocks");
        Ok(())
    };
    if mode.contains("GCM") {
        return with_aes!(key, Aes => match iv.len() {
            12 => {
                let (cipher, nonce) = (AesGcm::<Aes, U12>::new_from_slice(key)?, Nonce::<U12>::from_slice(iv));
                if encrypt { cipher.encrypt(nonce, data) } else { cipher.decrypt(nonce, data) }
            }
            16 => {
                let (cipher, nonce) = (AesGcm::<Aes, U16>::new_from_slice(key)?, Nonce::<U16>::from_slice(iv));
                if encrypt { cipher.encrypt(nonce, data) } else { cipher.decrypt(nonce, data) }
            }
            length => bail!("AES-GCM can't start from {length} bytes"),
        }
        .map_err(|_| anyhow!("The data doesn't fit the key")));
    }
    if mode.contains("ECB") {
        return with_aes!(key, Aes => match (encrypt, padded) {
            (true, true) => Ok(ecb::Encryptor::<Aes>::new_from_slice(key)?.encrypt_padded_vec_mut::<Pkcs7>(data)),
            (true, false) => {
                whole()?;
                Ok(ecb::Encryptor::<Aes>::new_from_slice(key)?.encrypt_padded_vec_mut::<NoPadding>(data))
            }
            (false, true) => {
                ecb::Decryptor::<Aes>::new_from_slice(key)?.decrypt_padded_vec_mut::<Pkcs7>(data).map_err(wrong)
            }
            (false, false) => {
                ecb::Decryptor::<Aes>::new_from_slice(key)?.decrypt_padded_vec_mut::<NoPadding>(data).map_err(wrong)
            }
        });
    }
    with_aes!(key, Aes => match (encrypt, padded) {
        (true, true) => {
            Ok(cbc::Encryptor::<Aes>::new_from_slices(key, iv)?.encrypt_padded_vec_mut::<Pkcs7>(data))
        }
        (true, false) => {
            whole()?;
            Ok(cbc::Encryptor::<Aes>::new_from_slices(key, iv)?.encrypt_padded_vec_mut::<NoPadding>(data))
        }
        (false, true) => {
            cbc::Decryptor::<Aes>::new_from_slices(key, iv)?.decrypt_padded_vec_mut::<Pkcs7>(data).map_err(wrong)
        }
        (false, false) => {
            cbc::Decryptor::<Aes>::new_from_slices(key, iv)?.decrypt_padded_vec_mut::<NoPadding>(data).map_err(wrong)
        }
    })
}

/// Signs with a private key in PKCS #8. Always with SHA-256, as in the phone app.
pub fn sign(name: &str, key: &[u8], data: &[u8]) -> Result<Vec<u8>> {
    let random = SystemRandom::new();
    if name.to_uppercase().starts_with("ECDSA") {
        let pair = EcdsaKeyPair::from_pkcs8(&ECDSA_P256_SHA256_ASN1_SIGNING, key).map_err(|_| anyhow!("Bad key"))?;
        return Ok(pair.sign(&random, data)?.as_ref().to_vec());
    }
    let pair = RsaKeyPair::from_pkcs8(key).map_err(|_| anyhow!("Bad key"))?;
    let mut signature = vec![0; pair.public_modulus_len()];
    pair.sign(&RSA_PKCS1_SHA256, &random, data, &mut signature)?;
    Ok(signature)
}

pub fn verify(name: &str, key: &[u8], signature: &[u8], data: &[u8]) -> bool {
    if name.to_uppercase().starts_with("ECDSA") {
        return UnparsedPublicKey::new(&ECDSA_P256_SHA256_ASN1, key).verify(data, signature).is_ok();
    }
    UnparsedPublicKey::new(&RSA_PKCS1_2048_8192_SHA256, key).verify(data, signature).is_ok()
}
