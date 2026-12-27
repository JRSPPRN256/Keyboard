package app.nazori.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.nazori.engine.Engine
import app.nazori.engine.EngineData
import app.nazori.engine.Genre
import app.nazori.engine.History
import app.nazori.engine.Lang
import app.nazori.engine.Pairs
import app.nazori.engine.UserWords
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors

/**
 * The one engine of the process, shared by the keyboard and the settings screens.
 * It is built on a worker thread. After that, only the main thread changes it.
 */
object Engines {
    class GenreInfo(val id: String, val label: String)

    sealed interface State {
        data object Loading : State
        class Ready(val engine: Engine) : State
        data object Failed : State
    }

    var state: State = State.Loading
        private set

    private var started = false
    private val waiting = ArrayList<() -> Unit>()
    private lateinit var userWords: UserWords
    private var genres: List<Pair<GenreInfo, Genre>> = emptyList()

    /** Runs [onReady] on the main thread once loading has ended, well or badly. */
    fun load(context: Context, onReady: () -> Unit) {
        if (state != State.Loading) { onReady(); return }
        waiting.add(onReady)
        if (started) return
        started = true
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val worker = Executors.newSingleThreadExecutor()
        worker.execute {
            val result = try {
                val engine = Engine(data(app), History(File(app.filesDir, "history.tsv")))
                val words = words(app)
                val list = genreList(app).map { it to readGenre(app, it.id) }
                val prefs = Prefs(app)
                engine.configure(words.all(), list.filter { prefs.genre(it.first.id) }.map { it.second })
                // The first list of predictions looks at the whole dictionary, which is too slow for the main thread.
                engine.predict(engine.noun, Lang.JA)
                Triple(engine, words, list)
            } catch (e: Exception) {
                Log.e("Nazori", "cannot load the dictionaries", e)
                null
            }
            main.post {
                if (result == null) state = State.Failed else {
                    userWords = result.second
                    genres = result.third
                    state = State.Ready(result.first)
                }
                waiting.forEach { it() }
                waiting.clear()
            }
        }
        worker.shutdown()
    }

    val ready: Engine? get() = (state as? State.Ready)?.engine

    fun words(context: Context): UserWords =
        if (::userWords.isInitialized) userWords else UserWords(File(context.filesDir, "words.tsv"))

    /** Applies the user dictionary and the chosen genres. */
    fun reconfigure(context: Context) {
        val prefs = Prefs(context)
        ready?.configure(words(context).all(), genres.filter { prefs.genre(it.first.id) }.map { it.second })
    }

    fun genreList(context: Context): List<GenreInfo> =
        if ("index.tsv" !in context.assets.list("genre").orEmpty()) emptyList()
        else context.assets.open("genre/index.tsv").bufferedReader().readLines().mapNotNull { line ->
            line.split('\t').takeIf { it.size >= 2 && !line.startsWith("#") }?.let { GenreInfo(it[0], it[1]) }
        }

    private fun readGenre(context: Context, id: String): Genre =
        context.assets.open("genre/$id.tsv").bufferedReader().useLines { Genre.parse(id, it) }

    private fun data(context: Context) = EngineData(
        grammar = map(context, "grammar"), japanese = map(context, "ja"), english = map(context, "en"),
        traceJapanese = map(context, "trace-ja"), traceFunctional = map(context, "trace-fn"), traceEnglish = map(context, "trace-en"),
        pairs = context.assets.open("pairs.tsv").bufferedReader().useLines { Pairs.parse(it) },
    )

    private fun map(context: Context, name: String): ByteBuffer =
        context.assets.openFd("dict/$name.bin").use { fd ->
            FileInputStream(fd.fileDescriptor).use { s ->
                s.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength).order(ByteOrder.LITTLE_ENDIAN)
            }
        }
}
