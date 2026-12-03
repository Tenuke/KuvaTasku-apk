# KuvaTasku – Android-sovellus ja lähdekoodi

[Lataa uusin asennettava APK Releases-sivulta](https://github.com/Tenuke/KuvaTasku-apk/releases/latest). Valitse Assets-kohdasta `KuvaTasku-<versio>-<koonti>-release.apk`. Sovellus vaatii Android 13:n tai uudemman.

Nykyinen versio: **1.22 (koonti 52)**. [Lataa APK suoraan](https://github.com/Tenuke/KuvaTasku-apk/releases/download/v1.22-52/KuvaTasku-1.22-52-release.apk).

KuvaTasku on paikallinen kuvamuisti ja galleria: löydä kuvat ja videot omilla tunnisteilla, otsikoilla, selitteillä ja sijainneilla. Kokoelmiin voi järjestää kuvia, videoita ja tekstiä. Paikallinen käyttö toimii ilman Microsoft-tiliä; OneDrive on valinnainen.

## Asennus puhelimeen

1. Avaa lataamasi APK selaimen latauksista tai puhelimen Tiedostot-sovelluksesta.
2. Jos puhelin estää asennuksen, avaa ilmoituksesta Asetukset ja ota Salli tästä lähteestä käyttöön sille sovellukselle, jolla avasit APK:n. Valikon nimi voi vaihdella puhelimittain.
3. Palaa APK:hon ja valitse Asenna. Jos KuvaTasku on jo puhelimessa, asenna päivityksenä; älä poista vanhaa sovellusta, jotta sen tiedot säilyvät.
4. Halutessasi poista asennuslupa asennuksen jälkeen kohdasta Asetukset → Sovellukset → Erityiskäyttöoikeudet → Tuntemattomien sovellusten asentaminen ja valitse sama selain tai tiedostosovellus.

[Googlen Android-ohje asennusluvan sallimiseen ja poistamiseen](https://support.google.com/android/answer/9457058?hl=fi).

## Paketti ja tarkistussumma

Julkaisu sisältää allekirjoitetun release-APK:n sekä `SHA256SUMS.txt`-tarkistussumman. Nykyinen pysyvä allekirjoitus on Android Debug -varmenne, joka on säilytetty aiempien asennusten päivitysyhteensopivuuden vuoksi. Paketti ei ole kehitystilassa. Google Play -kelpoisuutta ei ole varmennettu.

Tämä julkinen repositorio sisältää APK-jakelun, sovelluksen lähdekoodin, testit ja koontiajurit. APK ei sisällä käyttäjän kuvia, videoita, merkintöjä tai varmuuskopioita.

## Lähdekoodi ja kehittäjäohjeet

KuvaTaskun oma koodi ja dokumentaatio on julkaistu [MIT-lisenssillä](LICENSE). Saat tutkia, muuttaa ja forkata projektia lisenssin ehdoin. Riippuvuuksilla on omat [lisenssinsä](THIRD_PARTY_NOTICES.md).

- [Kehittäjälle: koonti, arkkitehtuuri, oma allekirjoitus ja OneDrive](docs/KEHITTAJALLE.md)
- [Tallennuksen toimintaperiaatteet, testaus ja tunnetut rajat](docs/TALLENNUS_JA_TESTAUS.md)
- [Julkisen lähteen varmennus](docs/VARMENNUS.md)
- [Muutosten tekeminen ja forkit](CONTRIBUTING.md)

Kloonaa `main`-haara: `git clone https://github.com/Tenuke/KuvaTasku-apk.git`. Julkinen lähde vastaa versiota 1.22 (koonti 52), jonka palautesähköposti on PalauteTasku@gmail.com. Uuden v1.22-52-julkaisun tagi sisältää sovelluslähteet. Vanhan v1.21-51-tagin automaattinen Source code -arkisto sisältää vain aiemman latausohjeen. Tarkat koonti- ja asennustulokset ovat [varmennusraportissa](docs/VARMENNUS.md).

Oman koonnin OneDrive on oletuksena pois käytöstä. Käyttöönotto tarvitsee oman rekisteröinnin ja allekirjoituksen; paikallinen käyttö toimii ilman niitä. Alkuperäisiä allekirjoitusavaimia tai käyttäjätietoja ei jaeta. Yksityinen kehitysrepo ja julkinen lähdetilannekuva ovat erillisiä, eikä synkronointi ole automaattinen.
