# Julkisen lähteen varmennus – 3.12.2026

## 1.22 (koonti 52) – julkisen lähteen päivitys

Päivityksen lähde on `a2cc0f8971b394af6c2dcd9d597b1eb86ed53981`, sama kuin julkaistun APK:n. Kolme muuttunutta sovellustiedostoa (`app/build.gradle.kts`, `AboutActivity.kt`, `strings.xml`) kopioitiin ja niiden SHA-256:t verrattiin alkuperäisiin. Muu sovelluskoodi säilyi ennallaan. OneDrive-asetus säilyi tyhjänä; kehittäjäohjeet ja MIT-lisenssi säilytettiin.

Julkisessa lähteessä ajettiin 3.12.2026 `./tools/gradle.ps1 :app:compileDebugKotlin :app:processDebugResources --gradle-user-home D:/Build/KuvaTasku/gradle-home --offline --console=plain`. BUILD SUCCESSFUL 3 min 35 s, 17 tehtävää (13 suoritettu, 4 ajan tasalla). BuildRoot oli ajon ajan erillinen `D:/Build/KuvaTasku/public-source-check-20261203`; versionoitu paths.json palautettiin alkuperäiseksi. Diff ja muutettujen tiedostojen sisältö tarkistettiin. Muutos koskee vain palautesähköpostia ja versioita, joten aiempia yksikkö- ja Android-testejä ei ajettu uudelleen.

Julkiseen jakeluun käytetään aiemmin koottua muuttamatonta release-APK:ta: 19 575 230 tavua, SHA-256 `c4bf3dbc30bc12a31f57cb19c39e4445f664aa2ed458a73a9a1aa033cd0ca8c3`. Alkuperäinen APK/AAB-koonti ja lint läpäisivät 3.12.2026 (23 min 4 s); allekirjoitukset, versiot, release-tila, AAB-rakenne ja tarkistussummat varmennettiin. APK asennettiin Xiaomi 2201116SG / Android 13 -puhelimeen päivityksenä tietoja tyhjentämättä. Palauteluonnoksen puhelinkoetta ei tehty. Julkista jakelua varten ei tehty uutta APK:ta tai asennusta. AAB säilyy yksityisenä. Play-kelpoisuutta ei ole varmennettu nykyisellä Android Debug -varmenteella.

Alla olevat 1.21:n tarkistukset säilyvät historiallisina tuloksina.

Lähdetilannekuva: `cc980ed4a0cf101e1056c568cb2bb2e9cfa16cdd`. Sovelluksen versio on 1.21 (koonti 51). Julkaistavat sovellustiedostot verrattiin SHA-256:lla alkuperäisiin versionoituihin tiedostoihin. Tarkoitukselliset julkaisuerot ovat tyhjä `tools/onedrive.json` sekä julkiseen käyttöön kirjoitetut dokumentit, lisenssit ja työohjeet. Sovelluksen Kotlin-, resurssi- ja Gradle-tiedostoja ei muutettu.

## Tietokonetarkistukset

Julkisessa lähdekopiossa ajettiin:

```powershell
./tools/gradle.ps1 :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug --gradle-user-home D:/Build/KuvaTasku/gradle-home --offline --console=plain
```

Tarkistuksen ajaksi `tools/paths.json`:n buildRoot oli erillinen `D:/Build/KuvaTasku/public-source-check-20261203`. Työkalujuurena oli olemassa oleva `D:/DevTools/KuvaTasku`; riippuvuusvälimuisti jaettiin olemassa olevan ympäristön kanssa yllä olevalla `--gradle-user-home`-valinnalla. Gradle-wrapper latasi oman tarkistussummalla suojatun jakelunsa eristettyyn oletusvälimuistiin ennen Gradlen argumenttien käsittelyä. Tämä ei ollut puhtaan koneen asennuskoe. Julkaistava paths.json palautettiin alkuperäisiin, kehittäjän omalla koneellaan muutettaviin oletuksiin ennen committia.

Tulos: **BUILD SUCCESSFUL, 9 min 14 s**, 45 tehtävää suoritettu.

- `OneDriveGraphTest`: 3 testiä, ei epäonnistumisia, virheitä tai ohituksia.
- `TransferCipherTest`: 9 testiä, ei epäonnistumisia, virheitä tai ohituksia.
- Android-testien Kotlin-lähteiden käännös onnistui.
- Lint: ei virheitä, 3 aiempaa varoitusta (`ObsoleteSdkInt` mipmap-v26-hakemistosta ja kaksi `MonochromeLauncherIcon`-varoitusta).

Paikalliset raportit jäivät erilliseen Build-juureen: `current/app/test-results/testDebugUnitTest` ja `current/app/reports/lint-results-debug.*`. Niitä ei versionoida. Ajoloki on `D:/Build/KuvaTasku/public-source-check-20261203.log`.

## Julkaistavan sisällön tarkistukset

Tiedostolista ja diff tarkistettiin. Julkaistava puu ei sisällä APK-/AAB-paketteja, tietokantoja, avaimia, DPAPI-asetuksia, paikallisia tunnusasetuksia tai yksityisen repon Git-historiaa. Tunnettujen yksityisavain- ja token-muotojen tekstihaku ei löytänyt osumia; tämä on rajattu tarkistus, ei täydellinen tietoturva-auditointi. Markdownin paikalliset linkit tarkistettiin. Git-diffin välilyöntitarkistus huomautti yhdestä alkuperäisestä OneDriveActivity.kt-tiedoston lopun tyhjästä rivistä; tiedosto säilytettiin muuttamattomana lähdevertailua varten. Muu julkaistava diff läpäisi tarkistuksen.

## Mitä ei tehty

Ei uutta APK-/AAB-koontia, asennusta, Android-testien suoritusta laitteella, pilvikirjoitusta tai toimintojen puhelinkoetta. Nykyinen julkaistu APK säilyi muuttamattomana. Oman forkin allekirjoitus, uusi OneDrive-rekisteröinti, puhdas käyttöönottokone ja muut käyttöjärjestelmät pitää varmentaa erikseen. Aiemman APK:n kokeiden rajat ovat [testausohjeessa](TALLENNUS_JA_TESTAUS.md).
