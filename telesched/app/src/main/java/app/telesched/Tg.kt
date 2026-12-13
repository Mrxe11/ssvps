package app.telesched

import android.app.Application
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class TdError(val code: Int, message: String) : Exception(message)

/** Thin wrapper around TDLib: auth state, chat cache, photo download, suspend calls. */
object Tg {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var app: Application
    @Volatile private var client: Client? = null
    @Volatile var started = false

    val auth = MutableStateFlow<TdApi.AuthorizationState?>(null)
    val tick = MutableStateFlow(0)
    val conn = MutableStateFlow("")
    val chats = ConcurrentHashMap<Long, TdApi.Chat>()
    val files = ConcurrentHashMap<Int, String>()
    private val requested = ConcurrentHashMap.newKeySet<Int>()

    @Synchronized
    fun start(a: Application) {
        if (started || !Prefs.hasKeys) return
        app = a
        started = true
        try { Client.execute(TdApi.SetLogVerbosityLevel().apply { newVerbosityLevel = 1 }) } catch (_: Throwable) {}
        client = Client.create(Client.ResultHandler { onUpdate(it) }, null, null)
    }

    private fun bump() { tick.value = tick.value + 1 }

    private fun onUpdate(o: TdApi.Object) {
        when (o) {
            is TdApi.UpdateAuthorizationState -> onAuth(o.authorizationState)
            is TdApi.UpdateConnectionState -> conn.value = when (o.state) {
                is TdApi.ConnectionStateReady -> ""
                is TdApi.ConnectionStateWaitingForNetwork -> "بانتظار الشبكة…"
                is TdApi.ConnectionStateConnectingToProxy -> "الاتصال عبر البروكسي…"
                is TdApi.ConnectionStateConnecting -> "جارٍ الاتصال بتيليجرام…"
                is TdApi.ConnectionStateUpdating -> "جارٍ التحديث…"
                else -> ""
            }
            is TdApi.UpdateNewChat -> { chats[o.chat.id] = o.chat; bump() }
            is TdApi.UpdateChatTitle -> { chats[o.chatId]?.title = o.title; bump() }
            is TdApi.UpdateChatPhoto -> { chats[o.chatId]?.photo = o.photo; bump() }
            is TdApi.UpdateChatPosition -> {
                if (o.position.list is TdApi.ChatListMain) {
                    chats[o.chatId]?.let { c ->
                        val l = (c.positions ?: emptyArray()).filter { it.list !is TdApi.ChatListMain }.toMutableList()
                        if (o.position.order != 0L) l.add(o.position)
                        c.positions = l.toTypedArray()
                        bump()
                    }
                }
            }
            is TdApi.UpdateFile -> {
                if (o.file.local.isDownloadingCompleted && o.file.local.path.isNotEmpty()) {
                    files[o.file.id] = o.file.local.path
                    bump()
                }
            }
            else -> {}
        }
    }

    private fun onAuth(s: TdApi.AuthorizationState) {
        auth.value = s
        when (s) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val p = TdApi.SetTdlibParameters().apply {
                    useTestDc = false
                    databaseDirectory = app.filesDir.absolutePath + "/td"
                    filesDirectory = app.filesDir.absolutePath + "/tdfiles"
                    databaseEncryptionKey = ByteArray(0)
                    useFileDatabase = true
                    useChatInfoDatabase = true
                    useMessageDatabase = true
                    useSecretChats = false
                    apiId = Prefs.apiId
                    apiHash = Prefs.apiHash
                    systemLanguageCode = "ar"
                    deviceModel = Build.MODEL
                    systemVersion = Build.VERSION.RELEASE
                    applicationVersion = "1.0"
                }
                client?.send(p, Client.ResultHandler { })
            }
            is TdApi.AuthorizationStateReady -> scope.launch { loadAllChats() }
            is TdApi.AuthorizationStateClosed -> { client = null; started = false }
            else -> {}
        }
    }

    private suspend fun loadAllChats() {
        repeat(40) {
            try {
                call(TdApi.LoadChats().apply { chatList = TdApi.ChatListMain(); limit = 100 })
            } catch (e: TdError) {
                return   // 404 = everything loaded
            }
        }
        bump()
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : TdApi.Object> call(f: TdApi.Function<T>): T = suspendCancellableCoroutine { c ->
        val cl = client
        if (cl == null) {
            c.resumeWithException(TdError(0, "not started"))
        } else {
            cl.send(f, Client.ResultHandler { r ->
                if (r is TdApi.Error) c.resumeWithException(TdError(r.code, r.message))
                else c.resume(r as T)
            })
        }
    }

    fun orderOf(c: TdApi.Chat): Long =
        (c.positions ?: emptyArray()).firstOrNull { it.list is TdApi.ChatListMain }?.order ?: 0L

    fun mainChats(): List<TdApi.Chat> =
        chats.values.filter { orderOf(it) != 0L }.sortedByDescending { orderOf(it) }

    fun ensurePhoto(c: TdApi.Chat) {
        val f = c.photo?.small ?: return
        if (files.containsKey(f.id)) return
        if (f.local.isDownloadingCompleted && f.local.path.isNotEmpty()) {
            files[f.id] = f.local.path
        } else if (requested.add(f.id)) {
            client?.send(
                TdApi.DownloadFile().apply { fileId = f.id; priority = 1; offset = 0; limit = 0; synchronous = false },
                Client.ResultHandler { }
            )
        }
    }

    fun logout() {
        client?.send(TdApi.LogOut(), Client.ResultHandler { })
        chats.clear(); files.clear(); requested.clear()
    }
}
