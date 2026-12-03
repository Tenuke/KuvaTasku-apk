# Koontityökalut

Aloita [kehittäjäohjeesta](../docs/KEHITTAJALLE.md): se kattaa käyttöönoton puhtaalla koneella, oman debug-avaimen, koontikomennot, ulkoiset hakemistot ja OneDrive-rekisteröinnin.

- `paths.json`: omat absoluuttiset työkalu- ja tuloshakemistot lähdepuun ulkopuolelle.
- `toolchain.json`: kiinnitetyt työkalut, latausosoitteet ja tarkistussummat.
- `setup.ps1`: asenna työkalut; `-Check` tarkistaa asennuksen.
- `gradle.ps1`: aja Gradle niin, että tulokset ja välimuistit jäävät lähdepuun ulkopuolelle.
- `test-setup.ps1`: eristetty ajurin testi väärän tarkistussumman ja lähdepuuhun osoittavan polun hylkäämiselle.
- `onedrive.json`: oman julkisen Android-asiakkaan Client ID; oletuksena tyhjä, ei asiakassalaisuutta.
- `package.ps1`: alkuperäisen ylläpitäjän ajuri, joka tarkistaa alkuperäisen yksityisen originin ja varmenteen. Ei sellaisenaan forkin julkaisukomento. Se voi asentaa APK:n yhdistettyyn puhelimeen. Käytä oman forkin release-koontiin kehittäjäohjeen suoraa Gradle-komentoa ja omaa allekirjoitusasetusta.

Avaimet ja salasanat kuuluvat turvallisesti repon ulkopuolelle. `.gitignore` ei ole salaisuuksien varasto eikä pilvisynkronoinnin esto.
