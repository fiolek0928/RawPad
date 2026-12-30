package com.rawedv.rawpad

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.min

data class PadState(
    val connected: Boolean = false,
    val axes: List<Float> = List(4) { 0f },
    val buttons: List<Float> = List(17) { 0f }
)

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var usbManager: UsbManager
    private var activeDevice: UsbDevice? = null
    private var readJob: Job? = null
    private var permissionPending = false
    private val padState = MutableStateFlow(PadState())

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    permissionPending = false
                    connect(false)
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> connect(true)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    permissionPending = false
                    val device = IntentCompat.getParcelableExtra(
                        intent,
                        UsbManager.EXTRA_DEVICE,
                        UsbDevice::class.java
                    )
                    if (device?.deviceName == activeDevice?.deviceName) disconnect()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setHideOverlayWindows(true)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        supportActionBar?.hide()
        setContentView(R.layout.activity_main)
        hideSystemBars()

        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        webView = findViewById(R.id.webView)
        ViewCompat.setOnApplyWindowInsetsListener(webView) { _, _ ->
            WindowInsetsCompat.CONSUMED
        }
        webView.setBackgroundColor(Color.parseColor("#11161D"))
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        setupWebView()

        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(this, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })

        lifecycleScope.launch {
            padState.collect {
                pushState(it)
                delay(4)
            }
        }

        webView.loadUrl(START_URL)
        connect(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        connect(true)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        hideSystemBars()
        connect(false)
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        unregisterReceiver(usbReceiver)
        disconnect()
        webView.destroy()
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val chromeVersion = Regex("Chrome/(\\d+)")
            .find(webView.settings.userAgentString)
            ?.groupValues?.get(1) ?: "130"

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/$chromeVersion.0.0.0 Safari/537.36"
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                injectBridge()
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                injectBridge()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val drm = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                    if (drm in request.resources) request.grant(arrayOf(drm)) else request.deny()
                }
            }
        }

        webView.requestFocus()
    }

    private fun injectBridge() {
        webView.evaluateJavascript(BRIDGE_SCRIPT, null)
        webView.evaluateJavascript(SCREEN_SCRIPT, null)
        pushState(padState.value)
    }

    private fun pushState(state: PadState) {
        val axes = state.axes.joinToString(",")
        val buttons = state.buttons.joinToString(",")
        webView.evaluateJavascript(
            "window.__rawpad&&window.__rawpad.update(${state.connected},[$axes],[$buttons]);",
            null
        )
    }

    private fun isGip(item: UsbInterface): Boolean =
        item.interfaceClass == 255 && item.interfaceSubclass == 71 && item.interfaceProtocol == 208

    private fun isX360(item: UsbInterface): Boolean =
        item.interfaceClass == 255 && item.interfaceSubclass == 93 && item.interfaceProtocol == 1

    private fun findInterface(device: UsbDevice): UsbInterface? =
        (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull {
                (isX360(it) || (isGip(it) && it.id == 0)) &&
                        findEndpoint(it, UsbConstants.USB_DIR_IN) != null
            }

    private fun findEndpoint(usbInterface: UsbInterface, direction: Int): UsbEndpoint? =
        (0 until usbInterface.endpointCount)
            .map { usbInterface.getEndpoint(it) }
            .firstOrNull {
                it.direction == direction && it.type == UsbConstants.USB_ENDPOINT_XFER_INT
            }

    private fun connect(requestIfNeeded: Boolean) {
        if (activeDevice != null) return
        val device = usbManager.deviceList.values
            .firstOrNull { findInterface(it) != null } ?: return
        if (usbManager.hasPermission(device)) {
            startReading(device)
        } else if (requestIfNeeded && !permissionPending) {
            permissionPending = true
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val intent = Intent(ACTION_USB_PERMISSION).setPackage(packageName)
            usbManager.requestPermission(device, PendingIntent.getBroadcast(this, 0, intent, flags))
        }
    }

    private fun startReading(device: UsbDevice) {
        val usbInterface = findInterface(device) ?: return
        val input = findEndpoint(usbInterface, UsbConstants.USB_DIR_IN) ?: return
        val output = findEndpoint(usbInterface, UsbConstants.USB_DIR_OUT)
        val connection = usbManager.openDevice(device) ?: return
        if (!connection.claimInterface(usbInterface, true)) {
            connection.close()
            return
        }
        activeDevice = device
        padState.value = PadState(connected = true)
        val gip = isGip(usbInterface)
        val mode = if (gip) "Xbox One/Series" else "Xbox 360"
        Toast.makeText(this, "Pad połączony: $mode", Toast.LENGTH_LONG).show()

        readJob = lifecycleScope.launch(Dispatchers.IO) {
            fun send(vararg values: Int) {
                val packet = ByteArray(values.size) { values[it].toByte() }
                output?.let { connection.bulkTransfer(it, packet, packet.size, 100) }
            }

            fun initialize() {
                if (!gip) {
                    send(0x01, 0x03, 0x06)
                    return
                }
                send(0x05, 0x20, 0x00, 0x01, 0x00)
                if (device.vendorId == 0x0E6F) {
                    send(0x0A, 0x20, 0x00, 0x03, 0x00, 0x01, 0x14)
                    send(0x06, 0x20, 0x00, 0x02, 0x01, 0x00)
                }
            }

            try {
                initialize()
                var guide = 0f
                val data = ByteArray(maxOf(input.maxPacketSize, 64))
                while (isActive) {
                    val length = connection.bulkTransfer(input, data, data.size, 100)
                    if (length < 0) {
                        delay(2)
                        continue
                    }
                    val type = data[0].toInt() and 0xFF
                    if (!gip) {
                        if (length >= 14 && type == 0x00 && data[1] == 0x14.toByte()) {
                            val parsed = parseX360(data)
                            padState.update { if (it.connected) parsed else it }
                        }
                    } else if (type == 0x02) {
                        initialize()
                    } else if (type == 0x20 && length >= 18) {
                        val parsed = parseGip(data, guide)
                        padState.update { if (it.connected) parsed else it }
                    } else if (type == 0x07 && length >= 5) {
                        if (data[1] == 0x30.toByte()) {
                            send(0x01, 0x20, data[2].toInt(), 0x09, 0x00, 0x07, 0x20, 0x02, 0, 0, 0, 0, 0)
                        }
                        guide = if (data[4].toInt() and 0x03 != 0) 1f else 0f
                        padState.update { it.copy(buttons = it.buttons.dropLast(1) + guide) }
                    }
                }
            } finally {
                connection.releaseInterface(usbInterface)
                connection.close()
            }
        }
    }

    private fun disconnect() {
        readJob?.cancel()
        readJob = null
        activeDevice = null
        padState.value = PadState()
    }

    private fun parseX360(data: ByteArray): PadState {
        val report = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val mask = report.getShort(2).toInt() and 0xFFFF
        val leftTrigger = (data[4].toInt() and 0xFF) / 255f
        val rightTrigger = (data[5].toInt() and 0xFF) / 255f
        return buildState(report, 6, mask, leftTrigger, rightTrigger)
    }

    private fun parseGip(data: ByteArray, guide: Float): PadState {
        val report = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val first = data[4].toInt() and 0xFF
        val second = data[5].toInt() and 0xFF
        var mask = (second and 0x0F) or
                ((second and 0x30) shl 4) or
                (second and 0xC0) or
                ((first and 0xF0) shl 8) or
                ((first and 0x0C) shl 2)
        if (guide > 0f) mask = mask or 0x0400
        val leftTrigger = (report.getShort(6).toInt() and 0x03FF) / 1023f
        val rightTrigger = (report.getShort(8).toInt() and 0x03FF) / 1023f
        return buildState(report, 10, mask, leftTrigger, rightTrigger)
    }

    private fun buildState(
        report: ByteBuffer,
        offset: Int,
        mask: Int,
        leftTrigger: Float,
        rightTrigger: Float
    ): PadState {
        fun bit(value: Int): Float = if (mask and value != 0) 1f else 0f
        val left = applyDeadzone(
            normalize(report.getShort(offset)),
            -normalize(report.getShort(offset + 2))
        )
        val right = applyDeadzone(
            normalize(report.getShort(offset + 4)),
            -normalize(report.getShort(offset + 6))
        )
        val buttons = listOf(
            bit(0x1000), bit(0x2000), bit(0x4000), bit(0x8000),
            bit(0x0100), bit(0x0200), leftTrigger, rightTrigger,
            bit(0x0020), bit(0x0010), bit(0x0040), bit(0x0080),
            bit(0x0001), bit(0x0002), bit(0x0004), bit(0x0008),
            bit(0x0400)
        )
        return PadState(true, left + right, buttons)
    }

    private fun normalize(value: Short): Float =
        if (value >= 0) value / 32767f else value / 32768f

    private fun applyDeadzone(x: Float, y: Float): List<Float> {
        val magnitude = hypot(x, y)
        if (magnitude <= DEADZONE) return listOf(0f, 0f)
        val scale = (min(magnitude, 1f) - DEADZONE) / (1f - DEADZONE) / magnitude
        return listOf((x * scale).coerceIn(-1f, 1f), (y * scale).coerceIn(-1f, 1f))
    }

    companion object {
        private const val ACTION_USB_PERMISSION = "com.rawedv.rawpad.USB_PERMISSION"
        private const val START_URL = "https://play.geforcenow.com/"
        private const val DEADZONE = 0.08f

        private val SCREEN_SCRIPT = """
            (function () {
                if (window.__rawscreen) return;
                window.__rawscreen = setInterval(function () {
                    var video = Array.from(document.querySelectorAll("video")).find(function (item) {
                        return item.videoWidth > 0 && !item.paused &&
                            item.getBoundingClientRect().width > window.innerWidth * 0.8;
                    });
                    if (!video) return;
                    var full = {
                        "position": "fixed",
                        "left": "0",
                        "top": "0",
                        "width": "100vw",
                        "height": "100vh",
                        "max-width": "none",
                        "max-height": "none",
                        "margin": "0",
                        "transform": "none",
                        "object-fit": "fill"
                    };
                    Object.keys(full).forEach(function (name) {
                        video.style.setProperty(name, full[name], "important");
                    });
                    for (var part = 0.05; part < 0.5; part += 0.05) {
                        document.elementsFromPoint(4, window.innerHeight * part).forEach(function (element) {
                            var box = element.getBoundingClientRect();
                            if (element !== video && box.left <= 2 && box.width > 0 &&
                                box.width < window.innerWidth * 0.1 &&
                                box.height < window.innerHeight * 0.35) {
                                element.style.setProperty("opacity", "0", "important");
                            }
                        });
                    }
                }, 1000);
            })();
        """.trimIndent()

        private val BRIDGE_SCRIPT = """
            (function () {
                if (window.__rawpad) return;
                var state = {
                    connected: false,
                    announced: false,
                    timestamp: performance.now(),
                    axes: [0, 0, 0, 0],
                    buttons: new Array(17).fill(0)
                };
                function snapshot() {
                    return {
                        id: "Xbox 360 Controller (XInput STANDARD GAMEPAD)",
                        index: 0,
                        connected: state.connected,
                        mapping: "standard",
                        timestamp: state.timestamp,
                        axes: state.axes.slice(),
                        buttons: state.buttons.map(function (value) {
                            return { value: value, pressed: value > 0.1, touched: value > 0 };
                        }),
                        vibrationActuator: null
                    };
                }
                function emit(name) {
                    var event = new Event(name);
                    Object.defineProperty(event, "gamepad", { value: snapshot() });
                    window.dispatchEvent(event);
                }
                Object.defineProperty(Navigator.prototype, "getGamepads", {
                    configurable: true,
                    writable: true,
                    value: function () {
                        return [state.connected ? snapshot() : null, null, null, null];
                    }
                });
                window.__rawpad = {
                    update: function (connected, axes, buttons) {
                        var changed = connected !== state.connected;
                        state.connected = connected;
                        state.axes = axes;
                        state.buttons = buttons;
                        state.timestamp = performance.now();
                        if (changed) {
                            state.announced = false;
                            emit(connected ? "gamepadconnected" : "gamepaddisconnected");
                        }
                        var pressed = buttons.some(function (value) { return value > 0.5; });
                        if (connected && pressed && !state.announced) {
                            state.announced = true;
                            emit("gamepadconnected");
                        }
                    }
                };
            })();
        """.trimIndent()
    }
}