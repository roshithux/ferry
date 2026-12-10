package app.ferry

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** A Mac advertising Ferry on this Wi-Fi. */
data class MacService(val id: String, val name: String, val host: String, val port: Int)

data class Activity(
    val incoming: Boolean,
    val title: String,
    val detail: String,
    val uri: Uri? = null,
    val time: Long = System.currentTimeMillis(),
    /** Full text for clipboard items, so tapping one can copy it again. */
    val text: String? = null,
)

/** A file on its way to or from the Mac, shown with a progress bar. */
data class Transfer(
    val id: Int,
    val name: String,
    val incoming: Boolean,
    val macName: String,
    val total: Long,
    val done: Long = 0,
    val startedAt: Long = SystemClock.elapsedRealtime(),
)

/** Counts bytes as they move and passes the total on a few times a second. */
class TransferMeter(val id: Int, private val total: Long) {
    private var done = 0L
    private var lastReport = 0L

    fun add(count: Int) {
        done += count
        val now = SystemClock.elapsedRealtime()
        if (done < total && now - lastReport < REPORT_EVERY_MS) return
        lastReport = now
        Ferry.updateTransfer(id, done)
    }

    private companion object {
        const val REPORT_EVERY_MS = 150L
    }
}

/** App-wide state and the send/receive operations shared by the service, activities and tile. */
object Ferry {
    private const val CHECK_EVERY_MS = 8_000L
    private const val RETRY_EVERY_MS = 4_000L

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val macs = MutableStateFlow<Map<String, MacService>>(emptyMap())
    val paired = MutableStateFlow<PairedMac?>(null)
    val activity = MutableStateFlow<List<Activity>>(emptyList())
    val busy = MutableStateFlow<String?>(null)
    val transfers = MutableStateFlow<List<Transfer>>(emptyList())
    val theme = MutableStateFlow(ThemeChoice.System)
    /** Whether the paired Mac answered a check (or reached us) just now. Only then can things be sent. */
    val macReachable = MutableStateFlow(false)
    /** True until the first check after pairing or starting has finished. */
    val checkingMac = MutableStateFlow(true)
    /** Ask [watchMac] to check right away, e.g. when the Wi-Fi comes back. */
    private val checkNow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val nextTransferId = AtomicInteger(1)

    @Volatile var serverPort = 0
    @Volatile var discovery: Discovery? = null
    lateinit var app: Context
        private set

    private val sendLock = Mutex()
    private val main = Handler(Looper.getMainLooper())

    val deviceName: String
        get() = Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    fun init(context: Context) {
        app = context.applicationContext
        Store.init(app)
        paired.value = Store.mac
        activity.value = Store.activity
        theme.value = Store.theme
    }

    fun setTheme(choice: ThemeChoice) {
        Store.theme = choice
        theme.value = choice
    }

    fun startService(context: Context) {
        ContextCompat.startForegroundService(context, Intent(context, FerryService::class.java))
    }

    fun checkMacSoon() {
        checkNow.tryEmit(Unit)
    }

    /**
     * Checks the paired Mac every few seconds: it has to answer, and still know this phone.
     * Seeing it announced on the Wi-Fi isn't enough; that can be stale, or the Mac may have
     * forgotten the phone. Runs while the service does.
     */
    suspend fun watchMac() {
        var failures = 0
        while (true) {
            val mac = paired.value
            if (mac == null) {
                macReachable.value = false
                checkingMac.value = true
                failures = 0
            } else {
                when (ping(mac)) {
                    PingResult.Ok -> {
                        failures = 0
                        macReachable.value = true
                    }
                    PingResult.Unpaired -> macForgotPhone(mac)
                    PingResult.Unreachable -> {
                        // One missed answer can be a busy network; two in a row means it's gone.
                        failures++
                        if (failures >= 2 || !macReachable.value) macReachable.value = false
                    }
                }
                if (paired.value == mac) checkingMac.value = false
            }
            val wait = if (macReachable.value) CHECK_EVERY_MS else RETRY_EVERY_MS
            withTimeoutOrNull(wait) { merge(checkNow, paired.drop(1).map { }).first() }
        }
    }

    private enum class PingResult { Ok, Unpaired, Unreachable }

    private suspend fun ping(mac: PairedMac): PingResult = withContext(Dispatchers.IO) {
        try {
            connect(mac, readTimeoutMs = 4_000).use { wire ->
                wire.writeHeader(
                    JSONObject().put("v", 1).put("type", "ping").put("id", Store.deviceId)
                        .put("token", mac.token).put("port", serverPort).put("size", 0)
                )
                val reply = wire.readHeader()
                when {
                    reply.optBoolean("ok") -> PingResult.Ok
                    reply.optString("code") == "unpaired" || reply.optString("error").contains("isn't paired") -> PingResult.Unpaired
                    // An older Mac that doesn't know "ping" has still accepted this phone's token.
                    else -> PingResult.Ok
                }
            }
        } catch (e: Exception) {
            PingResult.Unreachable
        }
    }

    /** The Mac reached us with the right token, so it's here. */
    fun heardFromMac() {
        macReachable.value = true
        checkingMac.value = false
    }

    /** The Mac forgot this phone, so the pairing is gone here too: the scanner shows again. */
    fun macForgotPhone(mac: PairedMac) {
        if (paired.value?.id != mac.id) return
        forgetMac()
        record(Activity(true, "${mac.name} unpaired this phone", "Scan its code to pair again"))
        toast("${mac.name} unpaired this phone")
    }

    /** Drops the pairing on this phone only, because the Mac no longer has it. */
    private fun forgetMac() {
        Store.mac = null
        paired.value = null
        macReachable.value = false
        discovery?.refresh()
    }

    // Pairing

    /** Pairs with a Mac picked from the list; the Mac asks its user to allow it and shows [code]. */
    suspend fun pair(mac: MacService, code: String) =
        pair(listOf(mac.host to mac.port), JSONObject().put("code", code))

    /** Pairs with the Mac whose QR code was scanned. Its key lets the pairing through without a prompt. */
    suspend fun pair(link: PairingLink) {
        val candidates = buildList {
            macs.value[link.id]?.let { add(it.host to it.port) }
            link.hosts.forEach { add(it to link.port) }
        }.distinct()
        if (candidates.isEmpty()) throw IOException("Couldn't find ${link.name}. Check that both are on the same Wi-Fi.")
        pair(candidates, JSONObject().put("key", link.key))
    }

    private suspend fun pair(candidates: List<Pair<String, Int>>, extra: JSONObject) = withContext(Dispatchers.IO) {
        var lastError: IOException? = null
        for ((host, port) in candidates) {
            val wire = try {
                // The Mac may wait for its user to click Allow, so give the reply plenty of time.
                Wire.connect(host, port, readTimeoutMs = 120_000)
            } catch (e: IOException) {
                lastError = e
                continue
            }
            wire.use {
                val header = JSONObject().put("v", 1).put("type", "pair").put("id", Store.deviceId)
                    .put("name", deviceName).put("port", serverPort)
                extra.keys().forEach { key -> header.put(key, extra.get(key)) }
                it.writeHeader(header)
                val reply = it.readHeader()
                if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "Pairing was declined on the Mac."))
                val paired = PairedMac(reply.getString("id"), reply.getString("name"), reply.getString("token"), host, port)
                Store.mac = paired
                this@Ferry.paired.value = paired
                heardFromMac()
                record(Activity(false, "Paired with ${paired.name}", ""))
            }
            return@withContext
        }
        throw IOException("Couldn't reach the Mac. Check that Ferry is open on it and both are on the same Wi-Fi.", lastError)
    }

    fun unpair() {
        val mac = paired.value
        Store.mac = null
        paired.value = null
        macReachable.value = false
        // Let the Mac know, so it shows its pairing code again. If it can't be reached, it keeps
        // the old pairing until a new one replaces it or it's forgotten there.
        if (mac != null) scope.launch {
            runCatching {
                connect(mac).use { wire ->
                    wire.writeHeader(
                        JSONObject().put("v", 1).put("type", "unpair").put("id", Store.deviceId)
                            .put("token", mac.token).put("size", 0)
                    )
                    wire.readHeader()
                }
            }
        }
        // Show every Mac on the Wi-Fi right away, in case the running search has gone quiet.
        discovery?.refresh()
    }

    fun rememberMacAddress(host: String?, port: Int) {
        val current = paired.value ?: return
        if (host == null) return
        val updated = current.copy(host = host, port = if (port > 0) port else current.port)
        if (updated != current) {
            Store.mac = updated
            paired.value = updated
        }
    }

    // Sending

    suspend fun sendText(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        send("Sending clipboard…", "text", bytes.size.toLong(), { it.put("clip", true) }) { wire, _ -> wire.writePayload(bytes) }
        record(Activity(false, "Clipboard to ${paired.value?.name ?: "Mac"}", preview(text), text = text))
    }

    /**
     * Reads the clipboard (call while an activity has focus; Android blocks it otherwise)
     * and sends its text or image in the background.
     */
    fun sendClipboard(context: Context) {
        val mac = paired.value ?: return toast("Open Ferry and pair with your Mac first.")
        val item = context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val image = item?.uri?.takeIf { context.contentResolver.getType(it)?.startsWith("image/") == true }
        val text = item?.text?.toString()
        when {
            image != null -> sendInBackground("Image sent to ${mac.name}") { sendUri(image, clip = true) }
            !text.isNullOrEmpty() -> sendInBackground("Clipboard sent to ${mac.name}") { sendText(text) }
            else -> toast("The clipboard is empty. Copy some text or an image first.")
        }
    }

    suspend fun sendUri(uri: Uri, clip: Boolean = false) {
        val resolver = app.contentResolver
        var name = "Shared file"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.let { name = it }
                if (!cursor.isNull(1)) size = cursor.getLong(1)
            }
        }
        // The protocol needs the size up front; some providers don't report it, so copy those first.
        var temp: File? = null
        if (size < 0) {
            temp = File.createTempFile("ferry", null, app.cacheDir)
            withContext(Dispatchers.IO) {
                (resolver.openInputStream(uri) ?: throw IOException("Couldn't open $name.")).use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
            }
            size = temp.length()
        }
        try {
            send("Sending $name…", "file", size, { it.put("name", name).put("clip", clip) }, progressName = name) { wire, meter ->
                val input = temp?.inputStream() ?: resolver.openInputStream(uri) ?: throw IOException("Couldn't open $name.")
                input.use { wire.writePayload(it, meter) }
            }
        } finally {
            temp?.delete()
        }
        record(Activity(false, name, "To ${paired.value?.name ?: "Mac"}", uri))
    }

    /** Runs [block] on [scope] and reports the outcome as a toast. */
    fun sendInBackground(success: String, block: suspend () -> Unit) = scope.launch {
        try {
            block()
            toast(success)
        } catch (e: Exception) {
            toast(e.message ?: "Couldn't send. Please try again.")
        }
    }

    private suspend fun send(
        label: String,
        type: String,
        size: Long,
        extra: (JSONObject) -> Unit,
        progressName: String? = null,
        body: (Wire, TransferMeter?) -> Unit,
    ) = sendLock.withLock {
        val mac = paired.value ?: throw IOException("Pair with your Mac first.")
        busy.value = label
        val meter = progressName?.let { beginTransfer(it, incoming = false, macName = mac.name, total = size) }
        try {
            withContext(Dispatchers.IO) {
                connect(mac).use { wire ->
                    val header = JSONObject().put("v", 1).put("type", type).put("id", Store.deviceId)
                        .put("token", mac.token).put("port", serverPort).put("size", size)
                    extra(header)
                    wire.writeHeader(header)
                    body(wire, meter)
                    val reply = wire.readHeader()
                    if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "${mac.name} refused the transfer."))
                }
            }
        } finally {
            meter?.let(::endTransfer)
            busy.value = null
        }
    }

    // Transfer progress

    fun beginTransfer(name: String, incoming: Boolean, macName: String, total: Long): TransferMeter {
        val transfer = Transfer(nextTransferId.getAndIncrement(), name, incoming, macName, total)
        transfers.update { it + transfer }
        Notifications.transferProgress(app, transfer)
        return TransferMeter(transfer.id, total)
    }

    fun updateTransfer(id: Int, done: Long) {
        val list = transfers.updateAndGet { list -> list.map { if (it.id == id && done > it.done) it.copy(done = done) else it } }
        list.firstOrNull { it.id == id }?.let { Notifications.transferProgress(app, it) }
    }

    fun endTransfer(meter: TransferMeter) {
        transfers.update { list -> list.filterNot { it.id == meter.id } }
        Notifications.transferEnded(app, meter.id)
    }

    private fun connect(mac: PairedMac, readTimeoutMs: Int = 30_000): Wire {
        val candidates = buildList {
            macs.value[mac.id]?.let { add(it.host to it.port) }
            mac.host?.let { add(it to mac.port) }
        }.distinct()
        var lastError: Exception? = null
        for ((host, port) in candidates) {
            try {
                return Wire.connect(host, port, readTimeoutMs).also { rememberMacAddress(host, port) }
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw IOException("Couldn't reach ${mac.name}. Check that Ferry is running on the Mac and both are on the same Wi-Fi.", lastError)
    }

    // Receiving (called by Inbox)

    fun receivedText(text: String, mac: PairedMac) {
        main.post {
            app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("From ${mac.name}", text))
        }
        record(Activity(true, "Clipboard from ${mac.name}", preview(text), text = text))
        toast("Copied from ${mac.name}")
    }

    /** [toClipboard] is set for images the Mac sent from its clipboard, such as screenshots. */
    fun receivedFile(uri: Uri, name: String, mac: PairedMac, toClipboard: Boolean) {
        if (toClipboard) {
            main.post {
                app.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newUri(app.contentResolver, "Image from ${mac.name}", uri))
            }
            record(Activity(true, "Image from ${mac.name}", "On the clipboard · Download/Ferry", uri))
            toast("Image copied from ${mac.name}")
            return
        }
        record(Activity(true, name, "From ${mac.name} · Download/Ferry", uri))
        Notifications.fileReceived(app, uri, name, mac.name)
    }

    /** What tapping a Recent item does: opens the file, or copies the text again. */
    fun open(context: Context, item: Activity) {
        val uri = item.uri
        if (uri != null) {
            // Received files can be deleted since, and shared-in files may no longer be readable.
            val exists = try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { it.moveToFirst() } == true
            } catch (e: SecurityException) {
                return toast("Ferry can no longer open ${item.title}. Find it in the app you shared it from.")
            } catch (e: Exception) {
                false
            }
            if (!exists) return toast("${item.title} is no longer on this phone.")
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (e: ActivityNotFoundException) {
                toast("No app on this phone can open ${item.title}.")
            } catch (e: SecurityException) {
                toast("Ferry can no longer open ${item.title}. Find it in the app you shared it from.")
            }
        } else if (item.text != null) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Ferry", item.text))
            toast("Copied")
        }
    }

    // Helpers

    private fun record(item: Activity) {
        Store.activity = activity.updateAndGet { (listOf(item) + it).take(MAX_RECENT) }
    }

    fun toast(message: String) {
        main.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }

    private const val MAX_RECENT = 20

    private fun preview(text: String): String {
        val line = text.lineSequence().firstOrNull().orEmpty()
        return if (line.length > 60) line.take(60) + "…" else line
    }
}
