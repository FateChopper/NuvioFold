//! Where this device is from, by its language settings.

const NAMES: &str = "AE the Emirates,AR Argentina,AT Austria,AU Australia,BE Belgium,BG Bulgaria,BR Brazil,CA Canada,\
CH Switzerland,CL Chile,CO Colombia,CY Cyprus,CZ Czechia,DE Germany,DK Denmark,EE Estonia,EG Egypt,ES Spain,FI Finland,\
FR France,GB the UK,GR Greece,HK Hong Kong,HR Croatia,HU Hungary,ID Indonesia,IE Ireland,IL Israel,IN India,IS Iceland,\
IT Italy,JP Japan,KR South Korea,LT Lithuania,LU Luxembourg,LV Latvia,MT Malta,MX Mexico,MY Malaysia,NL the Netherlands,\
NO Norway,NZ New Zealand,PE Peru,PH the Philippines,PL Poland,PT Portugal,RO Romania,RS Serbia,SA Saudi Arabia,SE Sweden,\
SG Singapore,SI Slovenia,SK Slovakia,TH Thailand,TR Turkey,TW Taiwan,UA Ukraine,US the US,VN Vietnam,ZA South Africa";

/// The country's code and its name, as in "Popular in Greece".
pub fn here() -> Option<(String, &'static str)> {
    of(&sys_locale::get_locale()?)
}

/// Whether `here` could have given this name.
pub fn is_country(name: &str) -> bool {
    NAMES.split(',').any(|entry| entry.split_once(' ').is_some_and(|(_, known)| known == name))
}

fn of(locale: &str) -> Option<(String, &'static str)> {
    let code = locale.split(['-', '_', '.']).skip(1).find(|part| part.len() == 2)?.to_uppercase();
    let name = NAMES.split(',').find_map(|entry| entry.split_once(' ').filter(|(known, _)| *known == code))?.1;
    Some((code, name))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_country_of_a_locale() {
        assert_eq!(of("el-GR"), Some(("GR".into(), "Greece")));
        assert_eq!(of("zh-Hant-TW"), Some(("TW".into(), "Taiwan")));
        assert_eq!(of("en_US.UTF-8"), Some(("US".into(), "the US")));
        assert_eq!(of("en"), None);
    }
}
