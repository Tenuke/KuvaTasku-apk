# Muutokset ja forkit

Lue ensin [kehittäjäohje](docs/KEHITTAJALLE.md) ja [tallennuksen sekä testauksen rajat](docs/TALLENNUS_JA_TESTAUS.md). Käytä omassa forkissa omaa allekirjoitusavainta, palvelurekisteröintiä ja tarvittaessa sovellustunnusta.

Rajaa muutos yhteen asiaan. Kerro mitä käyttäjän toiminnassa muuttuu, miksi, mitä tarkistit ja mitä jäi testaamatta. Tallennus-, lupa- ja migraatiomuutoksissa varmista aiempien tietojen säilyminen sekä virheestä palautuminen. Säilytä lisenssi- ja tekijätiedot.

Älä lisää kuvia käyttäjän kirjastosta, tietokantoja, varmuuskopioita, avaimia, salasanoja tai tokeneita. Käytä keinotekoista testiaineistoa. Älä julkaise ongelmaraportissa kirjautumisvastauksia tai esivaltuutettuja latausosoitteita. APK:t kuuluvat Releases-liitteisiin, eivät Gitiin.

Tämä julkinen repo alkoi jakelurepona ja sisältää nyt dokumentoidun lähdekooditilannekuvan. Yksityinen kehitysrepo säilyy erillisenä; tulevien versioiden synkronointia ei ole automatisoitu. Julkisen repon `main`-haara ja nykyinen APK voivat siksi edetä eri aikaan. Tarkista lähde- ja pakettiversioiden vastaavuus ennen muutosten pohjaksi ottamista.
