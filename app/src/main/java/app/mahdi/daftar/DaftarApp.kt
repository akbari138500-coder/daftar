package app.mahdi.daftar

import android.app.Application
import app.mahdi.daftar.data.DocumentRepository
import app.mahdi.daftar.data.RecentStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Manual DI: a handful of singletons doesn't justify a DI framework. */
class DaftarApp : Application() {
    lateinit var recents: RecentStore; private set
    lateinit var documents: DocumentRepository; private set
    /** Work that must outlive any one screen (engine startup). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        // Keeps Java crashes, native-crash exit reasons and logs so they can be shared from the app.
        CrashReporter.install(this)
        recents = RecentStore(this)
        documents = DocumentRepository(this)
        appScope.launch { documents.cleanupStaleFiles() }
    }
}
