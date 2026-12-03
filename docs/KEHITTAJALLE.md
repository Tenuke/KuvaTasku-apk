# Kehittäjälle

## Julkaistun lähteen alkuperä

Lähdekoodi julkaistiin 3.12.2026 yksityisen kehitysrepon commitista `cc980ed4a0cf101e1056c568cb2bb2e9cfa16cdd`. Sovelluksen Kotlin-, resurssi-, testi- ja Gradle-tiedostot vastaavat tätä tilannekuvaa. Nykyisen APK:n 1.21 (koonti 51) varsinainen lähdecommit on `e343b1a06c9c198933d2f71a7675368fb837b64d`; niiden välissä on vain dokumentaatiomuutoksia.

Julkiseen kopioon on lisätty MIT-lisenssi ja kehittäjäohjeet. `tools/onedrive.json` on tarkoituksella tyhjä (`{"clientId":""}`), joten omassa koonnissa OneDrive on pois käytöstä, kunnes määrität oman rekisteröinnin. Julkisen repon vanha julkaisutagi `v1.21-51` sisältää alkuperäisen latausohjeen, ei nyt lisättyä lähdekoodia. Kloonaa `main`-haara. Aiemman APK:n automaattinen Source code -arkisto ei siten sisällä sovelluslähteitä. Tämä julkaisu ei sisällä yksityisen repon Git-historiaa.

## Koodi alkuun

| Alue | Tiedostot hakemistossa `app/src/main/java/fi/kuvatasku` |
| --- | --- |
| Aloitus ja galleria | `IntroActivity.kt`, `GalleryActivity.kt`, `PhoneGallery.kt`, `GalleryAdapter.kt`, `ThumbnailLoader.kt` |
| Paikallinen tietokanta ja haku | `MediaStore.kt`, `PhotoMetadata.kt`, `TagGroups.kt`, `TagOperations.kt` |
| Palautettava tiedostokirjoitus | `MetadataRepository.kt`, `XmpMetadata.kt`, `Mp4Metadata.kt` |
| Kokoelmat ja tekstikohdat | `Instructions.kt`, `InstructionsActivity.kt`, `CollectionShare.kt` |
| Varmuuskopio ja laitesiirto | `DataTransfer.kt`, `TransferCipher.kt`, `BackupActivity.kt` |
| Valinnainen OneDrive | `OneDriveAuth.kt`, `OneDriveGraph.kt`, `CloudNotes.kt`, `CloudMediaActivity.kt`, `CloudBatchActivity.kt` |

Käyttöliittymä on suomenkielinen ja käyttää Androidin näkymäkomponentteja. Tekstit ovat `app/src/main/res/values/strings.xml`:ssä. `KuvaTaskuApp` ja paikallinen SQLite-tallennus ovat `MediaStore.kt`:ssä. Paikallinen tietokanta `kuvatasku.db` on versiossa 7; pilven paikalliset merkinnät ovat erillisessä `onedrive-metadata.db`:ssä. Tiedostojen nimiä `Instructions*` käytetään historiallisista syistä myös Kokoelmat-toiminnossa.

## Koonti Windowsissa

Tuettu ajuripolku on Windows x64, PowerShell 7 ja Git. Unix-tyyppinen `gradlew` kutsuu myös PowerShelliä; Linux- tai macOS-käyttöönottoa ei ole varmennettu.

1. Forkkaa ja kloonaa tämä julkinen repo. Avaa sen juuri PowerShell 7:ssä.
2. Muuta `tools/paths.json`:n `toolsRoot` ja `buildRoot` omiksi absoluuttisiksi poluiksesi. Molempien pitää olla lähdepuun ulkopuolella. Käytä forkille erillisiä hakemistoja, esimerkiksi `D:/DevTools/KuvaTaskuFork` ja `D:/Build/KuvaTaskuFork`. Nämä ovat paikallisia oletuksia, eivät palvelinyhteyksiä.
3. Aja `./tools/setup.ps1`. Asennus lataa kiinnitetyt työkalut ja tarkistaa niiden SHA-256:t. Hyväksy Android SDK:n lisenssit itse asennuskyselyssä. Aja sitten `./tools/setup.ps1 -Check`.
4. Aja alla olevat tietokonetarkistukset. Ensimmäinen ajo tarvitsee verkon; myöhemmin voit lisätä `--offline`.

```powershell
./tools/gradle.ps1 :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug --console=plain
```

Kiinnitetyt versiot ovat asetustiedostoissa: JDK 17.0.20.1, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, compileSdk 37.1, build-tools 37.0.0, targetSdk 37 ja minSdk 33. Riippuvuudet ovat `app/gradle.lockfile`:ssä. Käytä täsmällisiä debug-tehtäviä: yleinen `build` voi käynnistää release-allekirjoituksen tarkistuksen.

Moduulien tulokset syntyvät `buildRoot/current`-hakemistoon; Gradle-, Kotlin- ja SDK-käyttäjävälimuistit jäävät myös lähdepuun ulkopuolelle. Tavallinen koonti lukee aina repon `tools/paths.json`:n. Pelkkä `.gitignore` ei estä pilvipalvelua synkronoimasta tiedostoja.

### Oma debug-APK

Koodi olettaa oman pysyvän kehitysavaimen polussa `toolsRoot/android-user/debug.keystore`. Alkuperäisen sovelluksen avainta ei jaeta. Luo forkille oma avain kerran; säilytä se turvallisesti repon ulkopuolella. Korvaa alla oleva polku omalla `toolsRoot`-polullasi ja käytä asennetun JDK:n `keytool.exe`:ä. Komento kysyy salasanat vuorovaikutteisesti; Androidin tavallinen debug-asetus käyttää aliasnimeä `androiddebugkey` ja debug-salasanaa `android`.

```powershell
New-Item -ItemType Directory -Force D:/DevTools/KuvaTaskuFork/android-user
& 'D:/DevTools/KuvaTaskuFork/jdk/jdk-17.0.20.1+1/bin/keytool.exe' -genkeypair -keystore D:/DevTools/KuvaTaskuFork/android-user/debug.keystore -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=FI'
./tools/gradle.ps1 :app:assembleDebug --console=plain
```

APK syntyy `buildRoot/current/app/outputs/apk/debug/app-debug.apk`:ksi. Eri avaimella allekirjoitettu APK ei päivitä julkaistua KuvaTaskua. Käytä kokeiluun emulaattoria tai muuta erillistä testilaitetta. Jos haluat forkin alkuperäisen rinnalle, vaihda sovelluksen `applicationId` ja sovelluksen nimi. Päivitä samalla manifestin FileProvider-authority ja OneDriven paketti-/paluuosoiteviitteet; pelkkä `applicationId`-muutos ei riitä. Namespace ja Kotlin-paketti voivat pysyä entisinä, kun manifestin luokkaviitteet ratkaistaan oikein.

### Release ja oma jakelu

`tools/package.ps1` on alkuperäisen ylläpitäjän julkaisuajuri. Se tarkistaa nimenomaan yksityisen `Tenuke/KuvaTasku`-originin ja alkuperäisen varmenteen, voi asentaa APK:n yhdistettyyn puhelimeen ja `-Publish` lähettää julkaisuja alkuperäiseen repoon. Se ei ole forkille sellaisenaan soveltuva julkaisuohje.

Oman release-koonnin voi tehdä suoraan Gradle-ajurilla määrittämällä kaikki neljä ympäristömuuttujaa: `KUVATASKU_RELEASE_STORE_FILE`, `KUVATASKU_RELEASE_STORE_PASSWORD`, `KUVATASKU_RELEASE_KEY_ALIAS`, `KUVATASKU_RELEASE_KEY_PASSWORD`. Avaimen pitää olla lähdepuun ulkopuolella. Aja `./tools/gradle.ps1 :app:assembleRelease :app:bundleRelease :app:lintRelease --console=plain` ja poista salasanat prosessin ympäristöstä työn jälkeen. Käytä omaa allekirjoitusidentiteettiä ja omaa jakelukanavaa. Säilytä lisenssit ja riippuvuuksien ilmoitukset.

Nykyinen ladattava upstream-APK käyttää pysyvää Android Debug -varmennetta päivitysyhteensopivuuden vuoksi. Release-variantti ei ole debuggable, mutta varmenne ei sillä muutu tuotantovarmenteeksi. Alkuperäisen APK:n tai AAB:n Google Play -kelpoisuutta ei ole varmennettu.

## OneDrive omassa forkissa

Paikallinen käyttö ei tarvitse Microsoft-tiliä. Julkisen lähteen tyhjä Client ID pitää kirjautumisen pois käytöstä. Client ID ei ole salaisuus, mutta oma rekisteröinti erottaa forkin alkuperäisestä palvelukonfiguraatiosta.

Jos otat OneDriven käyttöön, luo oma Microsoftin julkisen Android-asiakkaan sovellusrekisteröinti henkilökohtaisten Microsoft-tilien tuella. Älä lisää client secret -salaisuutta Android-sovellukseen. Aseta oma Client ID `tools/onedrive.json`:iin. Rekisteröi oman pakettinimesi ja oman allekirjoitusvarmenteesi Base64 SHA-1:n mukainen Android-paluuosoite. Muuta sekä `OneDriveAuth.kt`:n `redirect_uri` että `AndroidManifest.xml`:n BrowserTabActivity-data vastaamaan rekisteröintiä. Manifestin polussa `=` on sellaisenaan; URI:ssa se on `%3D`. Alkuperäisen varmenteen paluuosoite ei toimi oman avaimen kanssa.

Koodi pyytää `Files.Read`-oikeuden selaamiseen ja erikseen `Files.ReadWrite`-oikeuden metatietokirjoitukseen. Se päivittää olemassa olevaa tiedostoa driveId/itemId-tunnisteilla ja If-Match-versioehdolla. Älä korvaa puuttuvaa tiedostoa uudella tai poista versioehtoa. `CLOUD_WRITES_VERIFIED` viittaa upstreamin aiempaan kokeeseen; se ei todista oman forkin tai oman rekisteröinnin toimintaa. Testaa eristetyllä keinotekoisella pilvitiedostolla ennen oikeaa aineistoa.

Viralliset lähteet: [MSAL Android](https://github.com/AzureAD/microsoft-authentication-library-for-android), [Androidin allekirjoitus](https://developer.android.com/studio/publish/app-signing).
