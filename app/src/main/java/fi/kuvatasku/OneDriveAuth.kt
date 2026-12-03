package fi.kuvatasku

import android.app.Activity
import android.content.Context
import com.microsoft.identity.client.*
import com.microsoft.identity.client.exception.MsalException
import org.json.JSONObject
import java.io.File

/** MSAL omistaa salatun token-välimuistin. Omiin asetuksiin tallennetaan vain
 * valitun tilin tunniste; kirjautumista ei käynnistetä sovelluksen avauksessa. */
class OneDriveAuth(private val activity: Activity) {
    companion object { private val configurationLock = Any() }
    private val preferences = activity.getSharedPreferences("onedrive", Context.MODE_PRIVATE)
    private var client: IMultipleAccountPublicClientApplication? = null
    var account: IAccount? = null
        private set
    val configured get() = BuildConfig.ONEDRIVE_CLIENT_ID.isNotBlank()
    val accountKey get() = account?.let { "${it.authority}/${it.id}" }
    // Ensimmäinen yhteys vain selaa. Metatietokirjoitus pyytää myöhemmin erikseen
    // Files.ReadWrite-suostumuksen, kun sen säilyttävä päivityspolku on varmennettu.
    private val scopes = listOf("https://graph.microsoft.com/Files.Read")

    fun initialize(done: (Result<Unit>) -> Unit) {
        if (!configured) { done(Result.success(Unit)); return }
        // Asiakastunnus ja redirect eivät ole salaisuuksia. Broker pois käytöstä:
        // uloskirjautuminen koskee vain KuvaTaskua, ei puhelimen muita sovelluksia.
        val config = JSONObject().put("client_id", BuildConfig.ONEDRIVE_CLIENT_ID)
            .put("redirect_uri", "msauth://fi.kuvatasku/b7XY1UxMssOyM50zshC01kB1Wog%3D")
            .put("account_mode", "MULTIPLE").put("authorization_user_agent", "BROWSER")
            .put("broker_redirect_uri_registered", false)
            .put("authorities", org.json.JSONArray().put(JSONObject().put("type", "AAD")
                .put("audience", JSONObject().put("type", "AzureADandPersonalMicrosoftAccount").put("tenant_id", "common"))))
        val file = File(activity.noBackupFilesDir, "onedrive-auth.json")
        synchronized(configurationLock) {
            // Toinen näkymä voi alustaa MSAL:n edellisen lukiessa asetustiedostoa.
            // Samaa tiedostoa ei katkaista ja kirjoiteta uudelleen jokaisella avauksella.
            if(!file.exists() || file.readText() != config.toString()) {
                val atomic = android.util.AtomicFile(file)
                val stream = atomic.startWrite()
                try { stream.write(config.toString().toByteArray()); atomic.finishWrite(stream) }
                catch(error: Exception) { atomic.failWrite(stream); throw error }
            }
        }
        PublicClientApplication.createMultipleAccountPublicClientApplication(activity.applicationContext, file,
            object : IPublicClientApplication.IMultipleAccountApplicationCreatedListener {
                override fun onCreated(application: IMultipleAccountPublicClientApplication) {
                    client = application
                    application.getAccounts(object : IPublicClientApplication.LoadAccountsCallback {
                        override fun onTaskCompleted(accounts: MutableList<IAccount>) {
                            account = accounts.firstOrNull { "${it.authority}/${it.id}" == preferences.getString("account", null) }
                            done(Result.success(Unit))
                        }
                        override fun onError(exception: MsalException) { done(Result.failure(AuthUnavailable())) }
                    })
                }
                override fun onError(exception: MsalException) { done(Result.failure(AuthUnavailable())) }
            })
    }
    class AuthUnavailable : Exception("OneDrive-kirjautuminen ei ole käytettävissä. Tarkista yhteys ja sovellusrekisteröinti.")
    class SignInRequired : Exception("Kirjaudu OneDriveen uudelleen.")
    fun signIn(done: (Result<Unit>) -> Unit) = authorize(scopes, done)
    fun grantWrite(done: (Result<Unit>) -> Unit) = authorize(listOf("https://graph.microsoft.com/Files.ReadWrite"), done)
    private fun authorize(requested: List<String>, done: (Result<Unit>) -> Unit) {
        val application = client ?: run { done(Result.failure(AuthUnavailable())); return }
        application.acquireToken(AcquireTokenParameters.Builder().startAuthorizationFromActivity(activity)
            .withScopes(requested).forAccount(account).withPrompt(Prompt.SELECT_ACCOUNT).withCallback(object : AuthenticationCallback {
                override fun onSuccess(result: IAuthenticationResult) {
                    account = result.account
                    preferences.edit().putString("account", accountKey).apply()
                    done(Result.success(Unit))
                }
                override fun onError(exception: MsalException) { done(Result.failure(AuthUnavailable())) }
                override fun onCancel() { done(Result.failure(Exception("Kirjautuminen peruutettiin."))) }
            }).build())
    }
    fun token(write: Boolean = false, done: (Result<String>) -> Unit) {
        val selected = account ?: run { done(Result.failure(SignInRequired())); return }
        val application = client ?: run { done(Result.failure(AuthUnavailable())); return }
        application.acquireTokenSilentAsync(AcquireTokenSilentParameters.Builder().forAccount(selected)
            .fromAuthority(selected.authority).withScopes(if(write) listOf("https://graph.microsoft.com/Files.ReadWrite") else scopes).withCallback(object : SilentAuthenticationCallback {
                override fun onSuccess(result: IAuthenticationResult) {
                    // Myöhästynyt verkkotyö ei saa jatkua tilin vaihtamisen jälkeen.
                    if (account?.id == selected.id && account?.authority == selected.authority &&
                        result.account.id == selected.id && result.account.authority == selected.authority) done(Result.success(result.accessToken))
                    else done(Result.failure(SignInRequired()))
                }
                override fun onError(exception: MsalException) { done(Result.failure(SignInRequired())) }
            }).build())
    }
    fun disconnect(done: (Result<Unit>) -> Unit) {
        val selected = account ?: run { done(Result.success(Unit)); return }
        client?.removeAccount(selected, object : IMultipleAccountPublicClientApplication.RemoveAccountCallback {
            override fun onRemoved() {
                account = null; preferences.edit().remove("account").apply(); done(Result.success(Unit))
            }
            override fun onError(exception: MsalException) { done(Result.failure(AuthUnavailable())) }
        }) ?: done(Result.failure(AuthUnavailable()))
    }
}
