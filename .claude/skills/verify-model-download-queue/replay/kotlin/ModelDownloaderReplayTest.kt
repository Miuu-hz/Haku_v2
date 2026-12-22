package com.bbpillow.haku.platform

import android.content.ContextWrapper
import com.bbpillow.haku.surface.onboarding.ModelChoice
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Replays the paths TLC finds in ModelDownloader.tla against the real [ModelDownloader], with a scripted server. */
class ModelDownloaderReplayTest {
  private val a = ModelChoice.E2B
  private val b = ModelChoice.E4B
  private val dir: File = Files.createTempDirectory("haku-replay").toFile()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val downloader = ModelDownloader(ContextWrapper(null), dir, scope, { false }, {})
  private val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  init { Server.connections.clear() }

  @AfterTest fun close() {
    Server.connections.forEach { it.send(Server.SIZE) }
    screen.cancel()
    scope.cancel()
  }

  /** Control: one pause and resume while the read hangs. The second job must wait for the first. */
  @Test fun onePauseAndResumeKeepsOneWriter() {
    downloader.start(a)
    val first = Server.await(1)
    first.send(10); awaitPart(a, 10)
    downloader.pause(a)
    downloader.start(a)
    Thread.sleep(500)
    assertEquals(1, Server.connections.size, "the resumed job connected while the paused one could still write")
    first.send(10)
    Server.await(2).send(Server.SIZE)
    awaitTrue("model file") { downloader.file(a).exists() }
    assertContentEquals(Server.body, downloader.file(a).readBytes())
  }

  /** OneWriterPerFile: pause, resume, pause, resume while the first read hangs. The first job is itself a resume, so it appends:
   *  a late chunk goes to the end of the file. (From zero it writes at its own offset, over identical bytes.) */
  @Test fun twoPausesAndResumesKeepTheFileIntact() {
    File(dir, a.fileName + ".part").writeBytes(Server.body.copyOf(10))
    downloader.start(a)
    val first = Server.await(1)
    first.send(10); awaitPart(a, 20)
    downloader.pause(a)
    downloader.start(a)
    Thread.sleep(100)
    downloader.pause(a)
    Thread.sleep(300)
    downloader.start(a)
    Thread.sleep(500)
    if (Server.connections.size == 2) { // the break: a second writer while the first is still open
      val second = Server.await(2)
      second.send(10); awaitPart(a, 30)
      first.send(10); awaitPart(a, 40) // the paused job's late chunk lands in the file
      downloader.pause(a)
      second.send(0)
      Thread.sleep(300)
      downloader.start(a)
      Server.await(3).send(Server.SIZE)
    } else {
      first.send(10)
      Server.await(2).send(Server.SIZE)
    }
    awaitTrue("model file") { downloader.file(a).exists() }
    assertContentEquals(Server.body, downloader.file(a).readBytes(), "the finished model file is corrupt")
  }

  /** DeleteSparesNewDownload: the thread that called delete() is busy while a new download of the same model runs. */
  @Test fun deleteLeavesALaterDownloadAlone() {
    val main = Executors.newSingleThreadExecutor()
    try {
      downloader.start(a)
      val first = Server.await(1)
      first.send(10); awaitPart(a, 10)
      val deleting = CoroutineScope(main.asCoroutineDispatcher()).launch { downloader.delete(a) }
      awaitTrue("delete began") { downloader.state.value == null }
      val busy = LinkedBlockingQueue<Unit>()
      main.execute { busy.take() }
      downloader.start(a)
      first.send(10)
      Thread.sleep(500)
      if (Server.connections.size == 2) {
        Server.await(2).send(Server.SIZE)
        awaitTrue("second download done") { downloader.state.value?.done == true }
        busy.put(Unit)
      } else {
        busy.put(Unit)
        Server.await(2).send(Server.SIZE)
        awaitTrue("second download done") { downloader.state.value?.done == true }
      }
      awaitTrue("delete returned") { deleting.isCompleted }
      assertTrue(downloader.file(a).exists(), "delete() removed the model that was downloaded after it")
    } finally {
      main.shutdownNow()
    }
  }

  /** QueueNeverStuck: the user deletes the running model and leaves the screen; the queued one must still start. */
  @Test fun leavingTheScreenDuringDeleteStillStartsTheQueue() {
    downloader.start(a)
    val first = Server.await(1)
    first.send(10); awaitPart(a, 10)
    downloader.start(b)
    screen.launch { downloader.delete(a) }
    awaitTrue("delete began") { downloader.state.value == null }
    screen.cancel()
    first.send(10)
    awaitTrue("the queued model never started; queued=${downloader.queued.value} busy=${downloader.busy.value}") {
      Server.connections.any { it.url.toString() == b.url }
    }
  }

  /** StoppedStaysStopped: start a queued model by hand while a delete is in progress, then pause it. */
  @Test fun pausedModelDoesNotRestartItself() {
    downloader.start(a)
    val first = Server.await(1)
    first.send(10); awaitPart(a, 10)
    downloader.start(b)
    screen.launch { downloader.delete(a) }
    awaitTrue("delete began") { downloader.state.value == null }
    downloader.start(b)
    downloader.pause(b)
    Thread.sleep(300)
    assertEquals(true, downloader.state.value?.paused, "the paused model is downloading again")
  }

  /** StoppedStaysStopped: the main screen is recreated, and calls resumeIfPartial, while a delete waits for the old job. */
  @Test fun resumeDoesNotUndoDelete() {
    downloader.start(a)
    val first = Server.await(1)
    first.send(10); awaitPart(a, 10)
    val deleting = screen.launch { downloader.delete(a) }
    awaitTrue("delete began") { downloader.state.value == null }
    downloader.resumeIfPartial(a)
    Thread.sleep(300)
    first.send(10)
    awaitTrue("delete returned") { deleting.isCompleted }
    Thread.sleep(300)
    assertEquals(1, Server.connections.size, "the deleted model is downloading again")
  }

  private fun awaitPart(choice: ModelChoice, bytes: Long) =
    awaitTrue("$bytes bytes in .part") { File(dir, choice.fileName + ".part").length() >= bytes }
}

private fun awaitTrue(what: String, condition: () -> Boolean) {
  val end = System.nanoTime() + 5_000_000_000L
  while (!condition()) {
    if (System.nanoTime() > end) throw AssertionError("timed out: $what")
    Thread.sleep(10)
  }
}

/** Serves [body] with Range support. A read blocks until the test calls [Connection.send]. */
private object Server {
  const val SIZE = 200
  val body = ByteArray(SIZE) { it.toByte() }
  val connections = CopyOnWriteArrayList<Connection>()

  init {
    URL.setURLStreamHandlerFactory { protocol ->
      if (protocol != "https") null else object : URLStreamHandler() {
        override fun openConnection(u: URL): URLConnection = Connection(u)
      }
    }
  }

  fun await(count: Int): Connection {
    awaitTrue("connection $count") { connections.size >= count }
    return connections[count - 1]
  }

  class Connection(url: URL) : HttpURLConnection(url) {
    private val grants = LinkedBlockingQueue<Int>()
    private var from = 0

    /** Lets the job read [bytes] more; 0 wakes a blocked read with no data left. */
    fun send(bytes: Int) = grants.put(bytes)

    override fun setRequestProperty(key: String, value: String) {
      if (key == "Range") from = value.removePrefix("bytes=").removeSuffix("-").toInt()
    }
    override fun getResponseCode(): Int { connections.add(this); return if (from > 0) 206 else 200 }
    override fun getContentLengthLong(): Long = (SIZE - from).toLong()
    override fun getHeaderField(name: String?): String? =
      if (name == "Content-Range" && from > 0) "bytes $from-${SIZE - 1}/$SIZE" else null
    override fun getInputStream(): InputStream = object : InputStream() {
      private var at = from
      override fun read(): Int = error("unused")
      override fun read(buf: ByteArray, off: Int, len: Int): Int {
        if (at >= SIZE) return -1
        val n = minOf(grants.take(), SIZE - at)
        if (n == 0) return -1
        body.copyInto(buf, off, at, at + n)
        at += n
        return n
      }
    }
    override fun connect() = Unit
    override fun disconnect() = Unit
    override fun usingProxy() = false
  }
}
