package app.mahdi.daftar

import android.app.Application
import app.mahdi.daftar.data.DocumentRepository
import app.mahdi.daftar.data.RecentStore

/** Manual DI: a handful of singletons doesn't justify a DI framework. */
class DaftarApp : Application() {
    lateinit var recents: RecentStore; private set
    lateinit var documents: DocumentRepository; private set

    override fun onCreate() {
        super.onCreate()
        recents = RecentStore(this)
        documents = DocumentRepository(this)
    }
}
