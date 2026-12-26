package org.freephone.v1

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class MainActivity : Activity() {
    private val deviceId = UUID.randomUUID().toString().take(8)
    private val peers = ConcurrentHashMap<String, Peer>()
    private lateinit var executor: ExecutorService

    @Volatile private var running = false
    @Volatile private var networkKey = ""
    @Volatile private var deviceName = ""
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var discoverySocket: DatagramSocket? = null

    private var multicastLock: WifiManager.MulticastLock? = null
    private lateinit var nameInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var messageInput: EditText
    private lateinit var statusText: TextView
    private lateinit var peersText: TextView
    private lateinit var logText: TextView
    private lateinit var connectButton: Button
    private lateinit var sendButton: Button
    private val logLines = ArrayDeque<String>()

    private data class Peer(
        val id: String,
        val name: String,
        val ip: String,
        @Volatile var lastSeen: Long
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        executor = Executors.newCachedThreadPool()
        buildUi()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFF101820.toInt())
        }
        scroll.addView(layout)

        fun label(text: String, size: Float = 15f) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(0xFFEAF4F8.toInt())
            setPadding(0, 12, 0, 8)
        }

        fun edit(hintText: String, secret: Boolean = false) = EditText(this).apply {
            hint = hintText
            textSize = 16f
            setSingleLine(true)
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9AAAB5.toInt())
            setPadding(16, 10, 16, 10)
            setBackgroundColor(0xFF263541.toInt())
            if (secret) inputType = 129
        }

        fun button(text: String) = Button(this).apply {
            this.text = text
            isAllCaps = false
        }

        layout.addView(label("FREEPHONE", 30f).apply {
            setTypeface(null, Typeface.BOLD)
            setTextColor(0xFF54D6D0.toInt())
        })
        layout.addView(label("شبكة محلية مستقلة • نسخة تجريبية 1.1"))
        nameInput = edit("اسم هذا الهاتف").apply { setText("FREE-$deviceId") }
        layout.addView(nameInput, matchWrap())
        keyInput = edit("كلمة مرور مشتركة (8 أحرف على الأقل)", true)
        layout.addView(keyInput, matchWrap())

        connectButton = button("بدء الشبكة")
        layout.addView(connectButton, matchWrap())
        statusText = label("الحالة: غير متصل")
        layout.addView(statusText)

        layout.addView(label("الأجهزة المكتشفة", 18f).apply {
            setTypeface(null, Typeface.BOLD)
        })
        peersText = label("لا توجد أجهزة بعد.")
        layout.addView(peersText)

        layout.addView(label("إرسال رسالة", 18f).apply {
            setTypeface(null, Typeface.BOLD)
        })
        messageInput = edit("اكتب رسالتك هنا")
        layout.addView(messageInput, matchWrap())
        sendButton = button("إرسال إلى جميع الأجهزة").apply { isEnabled = false }
        layout.addView(sendButton, matchWrap())

        layout.addView(label("سجل النشاط", 18f).apply {
            setTypeface(null, Typeface.BOLD)
        })
        logText = label("مرحباً بك في FREEPHONE")
        layout.addView(logText)

        setContentView(scroll)

        connectButton.setOnClickListener {
            if (running) stopNetwork() else startNetwork()
        }
        sendButton.setOnClickListener { sendMessage() }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = 10 }

    private fun startNetwork() {
        val passphrase = keyInput.text.toString()
        val enteredName = nameInput.text.toString().trim().ifBlank { "FREE-$deviceId" }

        if (passphrase.length < 8) {
            toast("كلمة المرور يجب أن تتكون من 8 أحرف على الأقل")
            return
        }
        if (running) return

        networkKey = passphrase
        deviceName = enteredName.replace("|", "-").take(32)
        running = true

        connectButton.text = "إيقاف الشبكة"
        sendButton.isEnabled = true
        statusText.text = "الحالة: بدء الخدمة..."

        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("freephone-multicast").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            addLog("تنبيه Wi-Fi multicast: ${e.message}")
        }

        executor.execute { tcpServerLoop() }
        executor.execute { discoveryListenerLoop() }
        executor.execute { discoveryAnnouncerLoop() }
        executor.execute { peerCleanupLoop() }
        addLog("بدأت الشبكة: TCP $TCP_PORT / UDP $DISCOVERY_PORT")
    }

    private fun stopNetwork() {
        if (!running) return
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        try { discoverySocket?.close() } catch (_: Exception) {}
        serverSocket = null
        discoverySocket = null

        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
        peers.clear()

        connectButton.text = "بدء الشبكة"
        sendButton.isEnabled = false
        statusText.text = "الحالة: متوقفة"
        peersText.text = "لا توجد أجهزة بعد."
        addLog("تم إيقاف الشبكة")
    }

    private fun tcpServerLoop() {
        try {
            ServerSocket().use { server ->
                server.reuseAddress = true
                server.bind(InetSocketAddress(TCP_PORT))
                server.soTimeout = 1200
                serverSocket = server

                while (running) {
                    try {
                        val client = server.accept()
                        executor.execute { handleClient(client) }
                    } catch (_: SocketTimeoutException) {
                        // Periodically check running.
                    }
                }
            }
        } catch (e: Exception) {
            if (running) addLog("خطأ خادم TCP: ${e.message}")
        } finally {
            serverSocket = null
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            try {
                client.soTimeout = 10000
                val encoded = DataInputStream(client.getInputStream()).readUTF()
                val plain = Crypto.decrypt(encoded, networkKey)
                val sender = client.inetAddress.hostAddress ?: "جهاز قريب"
                addLog("رسالة من $sender: $plain")
            } catch (e: Exception) {
                addLog("تعذر قراءة الرسالة: ${e.message}")
            }
        }
    }

    private fun discoveryListenerLoop() {
        try {
            DatagramSocket(null).use { socket ->
                socket.reuseAddress = true
                socket.broadcast = true
                socket.bind(InetSocketAddress(DISCOVERY_PORT))
                socket.soTimeout = 1200
                discoverySocket = socket
                val buffer = ByteArray(1024)

                while (running) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val raw = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val parts = raw.split("|", limit = 3)

                        if (parts.size == 3 &&
                            parts[0] == PROTOCOL_TAG &&
                            parts[1] != deviceId &&
                            parts[1].length <= 32
                        ) {
                            val ip = packet.address.hostAddress ?: continue
                            peers[parts[1]] = Peer(
                                id = parts[1],
                                name = parts[2].take(32),
                                ip = ip,
                                lastSeen = System.currentTimeMillis()
                            )
                            refreshPeers()
                        }
                    } catch (_: SocketTimeoutException) {
                        // Continue while active.
                    }
                }
            }
        } catch (e: Exception) {
            if (running) addLog("خطأ اكتشاف الأجهزة: ${e.message}")
        } finally {
            discoverySocket = null
        }
    }

    private fun discoveryAnnouncerLoop() {
        try {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                while (running) {
                    val payload = "$PROTOCOL_TAG|$deviceId|$deviceName"
                        .toByteArray(Charsets.UTF_8)
                    try {
                        val packet = DatagramPacket(
                            payload,
                            payload.size,
                            InetAddress.getByName("255.255.255.255"),
                            DISCOVERY_PORT
                        )
                        socket.send(packet)
                    } catch (e: Exception) {
                        if (running) addLog("تعذر بث الاكتشاف: ${e.message}")
                    }
                    try {
                        Thread.sleep(2500)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        } catch (e: Exception) {
            if (running) addLog("خطأ خدمة البث: ${e.message}")
        }
    }

    private fun peerCleanupLoop() {
        while (running) {
            val cutoff = System.currentTimeMillis() - PEER_TIMEOUT_MS
            peers.entries.removeIf { it.value.lastSeen < cutoff }
            refreshPeers()
            try {
                Thread.sleep(3000)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun sendMessage() {
        val message = messageInput.text.toString().trim()
        if (message.isEmpty()) return

        val targets = peers.values.toList()
        if (targets.isEmpty()) {
            toast("لم يتم اكتشاف أي هاتف. تأكد من اتصال الأجهزة بالشبكة نفسها.")
            return
        }

        val encrypted = try {
            Crypto.encrypt(message, networkKey)
        } catch (e: Exception) {
            toast("تعذر تشفير الرسالة: ${e.message}")
            return
        }

        messageInput.setText("")
        addLog("أنت: $message")

        targets.forEach { peer ->
            executor.execute {
                try {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(peer.ip, TCP_PORT), 4000)
                        socket.soTimeout = 8000
                        DataOutputStream(socket.getOutputStream()).use { output ->
                            output.writeUTF(encrypted)
                            output.flush()
                        }
                    }
                    addLog("تم إرسال الرسالة إلى ${peer.name}")
                } catch (e: Exception) {
                    addLog("فشل الإرسال إلى ${peer.name}: ${e.message}")
                }
            }
        }
    }

    private fun refreshPeers() {
        val active = peers.values
            .filter { System.currentTimeMillis() - it.lastSeen < PEER_TIMEOUT_MS }
            .sortedBy { it.name }

        runOnUiThread {
            peersText.text = if (active.isEmpty()) {
                "لا توجد أجهزة بعد."
            } else {
                active.joinToString("\n") { "• ${it.name}  (${it.ip})" }
            }
            if (running) {
                statusText.text = "الحالة: تعمل • الأجهزة المكتشفة: ${active.size}"
            }
        }
    }

    private fun addLog(line: String) {
        runOnUiThread {
            logLines.addLast(line)
            while (logLines.size > 40) logLines.removeFirst()
            logText.text = logLines.joinToString("\n")
        }
    }

    private fun toast(message: String) {
        runOnUiThread {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        stopNetwork()
        if (::executor.isInitialized) executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        const val TCP_PORT = 45455
        const val DISCOVERY_PORT = 45454
        const val PROTOCOL_TAG = "FREE1"
        const val PEER_TIMEOUT_MS = 12000L
    }
}

private object Crypto {
    private val salt = "FREEPHONE-V1-PROTOTYPE".toByteArray(Charsets.UTF_8)
    private val secureRandom = SecureRandom()

    private fun deriveKey(passphrase: String): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 150_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(text: String, passphrase: String): String {
        val nonce = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            deriveKey(passphrase),
            GCMParameterSpec(128, nonce)
        )
        val ciphertext = cipher.doFinal(text.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(nonce + ciphertext)
    }

    fun decrypt(encoded: String, passphrase: String): String {
        val combined = Base64.getDecoder().decode(encoded)
        require(combined.size >= 28) { "حزمة مشفرة غير صالحة" }

        val nonce = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            deriveKey(passphrase),
            GCMParameterSpec(128, nonce)
        )
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }
}
