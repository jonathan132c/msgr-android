package app.msgr.android.net

import app.msgr.core.live.LiveSocket
import app.msgr.core.live.LiveSocketFactory
import app.msgr.core.live.LiveSocketListener
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException

/**
 * :core's [LiveSocketFactory] over OkHttp (MSGR-3.7-ANDROID): wss://<host>/v1/websocket on MsgrHttp's one client, with
 * the device's Basic credential on the upgrade. Maps OkHttp's events one to one; a refused upgrade reports its HTTP
 * status (401 = the credential was refused). Never logs a frame.
 */
object OkHttpLiveSocketFactory : LiveSocketFactory {
    private const val NORMAL_CLOSURE = 1000

    override fun open(listener: LiveSocketListener): LiveSocket {
        val socket =
            try {
                MsgrHttp.newWebSocket(Bridge(listener))
            } catch (_: IOException) {
                // No credential right now: report it like a network failure, so the client backs off and retries.
                listener.onFailure(null)
                return Closed
            }
        return object : LiveSocket {
            override fun send(text: String): Boolean = socket.send(text)

            override fun close(
                code: Int,
                reason: String,
            ) {
                socket.close(code, reason)
            }
        }
    }

    /** OkHttp's listener, forwarding each event to :core's. */
    private class Bridge(
        private val listener: LiveSocketListener,
    ) : WebSocketListener() {
        override fun onOpen(
            webSocket: WebSocket,
            response: Response,
        ) = listener.onOpen()

        override fun onMessage(
            webSocket: WebSocket,
            text: String,
        ) = listener.onFrame(text)

        override fun onClosing(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) {
            // Answer the server's close at once with a plain 1000 (echoing its code could be a reserved one, such
            // as 1005); onClosed then reports the SERVER's code, e.g. 4409.
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onClosed(
            webSocket: WebSocket,
            code: Int,
            reason: String,
        ) = listener.onClosed(code)

        override fun onFailure(
            webSocket: WebSocket,
            t: Throwable,
            response: Response?,
        ) = listener.onFailure(response?.code)
    }

    /** The socket that never opened. */
    private object Closed : LiveSocket {
        override fun send(text: String): Boolean = false

        override fun close(
            code: Int,
            reason: String,
        ) = Unit
    }
}
