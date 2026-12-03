# Kolmansien osapuolten lisenssit

KuvaTaskun oma lähdekoodi, dokumentaatio ja mukana toimitetut sovelluskuvat julkaistaan juuren [MIT-lisenssillä](LICENSE). Kuvissa on käyttäjän toimittamaa ja projektia varten generoitua aineistoa. MIT ei muuta ulkopuolisten kirjastojen tai työkalujen lisenssejä.

| Osa | Lisenssi ja alkuperä |
| --- | --- |
| Gradle-wrapper (`gradle/wrapper/gradle-wrapper.jar`) | Apache-2.0; [wrapperin mukana oleva lisenssi](LICENSES/Gradle-wrapper-LICENSE.txt), [Gradlen ilmoitukset](LICENSES/Gradle-NOTICE.txt), [Gradle](https://github.com/gradle/gradle) |
| MSAL Android | MIT, Microsoft Corporation; [lisenssi](LICENSES/MSAL-MIT.txt), [upstream](https://github.com/AzureAD/microsoft-authentication-library-for-android) |
| AndroidX Core, Lifecycle, ExifInterface, Annotation ja AndroidX Test | Apache-2.0; [AndroidX](https://android.googlesource.com/platform/frameworks/support/), [lisenssi](LICENSES/Apache-2.0.txt) |
| JUnit 4 (testiriippuvuus) | EPL-1.0; [upstreamin lisenssi](https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt) |

Kirjastot ratkaistaan koonnissa; niitä ei ole kopioitu lähdepuuhun. `app/gradle.lockfile` sisältää myös välilliset riippuvuudet. Yllä oleva taulukko kuvaa suorat riippuvuudet ja mukana jaetun wrapperin, ei kaikkien transitiviisten osien täydellistä lisenssi-inventaariota. Oman APK:n jakelijan pitää tarkistaa ratkaistujen riippuvuuksien lisenssit ja säilyttää niiden vaatimat ilmoitukset; älä merkitse koko riippuvuusjoukkoa MIT-lisensoiduksi.

JDK:n ja Android SDK:n asentaminen sekä niiden lisenssien hyväksyminen tapahtuu erikseen. Niitä tai alkuperäisen sovelluksen allekirjoitusavainta ei jaeta tässä repositoriossa.
