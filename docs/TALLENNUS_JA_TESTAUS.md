# Tallennus ja testaus

## Muutoksissa säilytettävät ominaisuudet

- Galleria lukee Androidin MediaStorea. Koko kirjastoa ei tuoda tietokantaan; käyttäjän omat merkinnät tallennetaan. URI-viitteet ja niiden käyttöoikeudet kuuluvat laitteelle. Luvan peruminen tai puuttuva tiedosto ei saa poistaa merkintöjä.
- Tunniste, otsikko, selite ja käyttäjän tekstimuotoinen sijainti kirjoitetaan tuettujen JPEG-, PNG-, WebP- ja MP4-tiedostojen XMP:hen sekä paikalliseen tietokantaan. Sijaintiteksti ei korvaa GPS:ää. Muita muotoja ei muunneta automaattisesti.
- Paikalliset tiedosto- ja tietokantaerät ovat palautettavia. `MetadataRepository` valmistelee tiedostot ja säilyttää alkuperäiset yksityisessä `files/metadata-transactions`-hakemistossa. Virhe peruu erän; keskeytyksen jälkeen palautus voi tarvita uuden muokkausluvan. Älä poista palautuskopioita tai tyhjennä sovellustietoja keskeneräisen työn aikana.
- MP4-kirjoitus ei pakkaa videota tai ääntä uudelleen. Fragmentoitua, avoimeksi päättyvää tai muuten tukematonta rakennetta ei muuteta. Testaa pikselit/video-/äänidata, GPS, kierto ja muut metatiedot, ei vain tunnisteen takaisinlukua.
- Kokoelma sisältää järjestettyjä mediaviitteitä ja itsenäistä tekstiä. Teksti ei luo median hakemistoriviä. Kansikuva on erillinen viite. Migraatioiden pitää säilyttää liitokset, järjestys, kansikuvat ja puuttuvien tiedostojen merkinnät.
- Salattu siirtovarmuuskopio ei sisällä alkuperäisiä mediatiedostoja tai MSAL-tokeneita. Tietojen tuonti yhdistää merkinnät; vanhan laitteen URI:t vaativat uudelleenyhdistämisen. Älä oleta saman URI-tekstin tarkoittavan samaa tiedostoa toisessa laitteessa.
- OneDriven paikalliset merkinnät ovat tilikohtaisia. Pilvierä ei ole atominen: jo valmistuneet tiedostot säilyvät ja ensimmäinen virhe pysäyttää loput. Epäselvä kirjoitustulos tarkistetaan ennen uutta yritystä. Kirjoitus kohdistuu olemassa olevaan tiedostoon versioehdolla, ja tulos luetaan takaisin.

## Tarkistukset

Tietokonetestit ovat `app/src/test`:ssä: `TransferCipherTest` testaa salatun muodon palautumista, virheitä ja väärää salasanaa, `OneDriveGraphTest` rajattuja Graph-polkuja. Ne eivät todista Androidin tietokanta-, lupa- tai elinkaarikäyttäytymistä.

Android-testit ovat `app/src/androidTest`:ssä. Keskeisiä kokonaisuuksia ovat `MetadataTest`, `BatchTagTest`, `Mp4MetadataTest`, `InstructionsTest`, `ReviewFixesTest` ja UI-testit. Tutustu testin valmisteluun ennen ajamista: osa tekee laitteelle keinotekoista mediaa. Käytä erillistä emulaattoria tai testilaitetta. Älä käsittele käyttäjän omaa kirjastoa testiaineistona.

```powershell
./tools/gradle.ps1 :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug --console=plain
# Kun oma avain ja erillinen Android 13+ -testilaite ovat valmiina:
./tools/gradle.ps1 :app:connectedDebugAndroidTest --console=plain
```

Jälkimmäinen komento kokoaa ja asentaa testattavan debug-sovelluksen ja erillisen testipaketin yhdistettyyn laitteeseen. Asenna ensin Android SDK:n `platform-tools` SDK Managerilla ja ota erillisen testilaitteen USB-virheenkorjaus käyttöön tai käynnistä testiemulaattori. Älä aja komentoa käyttäjän varsinaiseen KuvaTasku-asennukseen. Pilvitestit tarvitsevat erikseen konfiguroidun kirjautumisen ja keinotekoisen testikohteen; pelkkä testien kääntyminen ei ole pilvikoe.

Tee tallennusmuutoksissa myös uudelleenkäynnistys, puuttuva tiedosto, luvan epääminen/peruminen, virhe ja keskeytyksestä palautuminen. Paikallinen hyväksymispolku: lisää erilliseen testikuvaan tunnisteet `Testikuva` ja `hakukoe`, sulje sovellus, avaa uudelleen ja löydä kuva kummallakin sanalla. Säilytä testidatan eristys tietokanta- ja migraatiokokeissa.

## Julkaisun todellinen varmennustaso

Versio 1.22 (koonti 52), lähde a2cc0f8971b394af6c2dcd9d597b1eb86ed53981, koottiin 3.12.2026: release-APK/AAB, lint, allekirjoitukset, versiot, release-tila, AAB-rakenne ja tarkistussummat läpäisivät. APK asennettiin Xiaomi 2201116SG / Android 13 -puhelimeen päivityksenä tietoja tyhjentämättä. Palauteluonnoksen avaamista ja vastaanottajaa ei kokeiltu puhelimella. Julkisesti jaetaan sama APK; AAB säilyy yksityisenä. Alla on aiemman version koe.


APK 1.21 (koonti 51), lähde `e343b1a06c9c198933d2f71a7675368fb837b64d`, koottiin 2.12.2026. APK/AAB, lint, allekirjoitukset, versionumerot, kehitystilan puuttuminen, AAB-rakenne ja ladattujen liitteiden tarkistussummat tarkistettiin. Release-APK päivitettiin Xiaomi 2201116SG / Android 13 -puhelimeen tietoja tyhjentämättä. Pystysovitus ja logo tarkistettiin kuvakaappauksesta.

Tämä ei ollut koko sovelluksen regressiokoe. Android 14–17:n kattava laitevarmennus, oikea kahden laitteen varmuuskopiointi/palautus ja laaja pilvierien virhekoe ovat edelleen avoimia. Aiempaa rajattua yhden PNG-tiedoston OneDrive-päivityskoetta ei pidä yleistää kaikkiin tiedostomuotoihin, yritystileihin tai oman forkin rekisteröintiin. OneDriven oman haun XMP-tukea ei ole varmennettu.

Julkisen lähdekopion 3.12.2026 tietokonetarkistusten todellinen tulos kirjataan tiedostoon [VARMENNUS.md](VARMENNUS.md). Lähdekoodin julkaiseminen ei itsessään ole uusi APK-koonti tai puhelinkoe.
