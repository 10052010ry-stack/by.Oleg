package com.helper.admin

import android.app.*
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.*
import android.widget.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.regex.Pattern

class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: LinearLayout
    private lateinit var expandedPanel: LinearLayout
    private lateinit var etPlayerId: EditText
    private lateinit var etAnsTemplate: EditText

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var screenWidth = 1080
    private var screenHeight = 2400
    private var screenDensity = 420

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = resources.displayMetrics
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi

        setupOverlayUI()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultCode = intent?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra("DATA", Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra("DATA")
        }

        if (resultCode == Activity.RESULT_OK && data != null) {
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = mpManager.getMediaProjection(resultCode, data)
            setupVirtualDisplay()
        }
        return START_NOT_STICKY
    }

    private fun setupVirtualDisplay() {
        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "ScreenCapture",
            screenWidth, screenHeight, screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface, null, null
        )
    }

    private fun setupOverlayUI() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 50
            y = 200
        }

        floatingView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#CC1E1E1E"))
            setPadding(16, 16, 16, 16)
        }

        // Верхняя плашка (кнопка свернуть/развернуть + перетаскивание)
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val btnToggle = Button(this).apply {
            text = "ADM"
            textSize = 12f
            setBackgroundColor(Color.parseColor("#D32F2F"))
            setTextColor(Color.WHITE)
        }

        val btnQuickScan = Button(this).apply {
            text = "🔍 ID"
            textSize = 12f
            setOnClickListener { scanScreenForId() }
        }

        headerRow.addView(btnToggle)
        headerRow.addView(btnQuickScan)

        // Развернутая панель
        expandedPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 12, 0, 0)
        }

        etPlayerId = EditText(this).apply {
            hint = "ID игрока"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 14f
        }

        etAnsTemplate = EditText(this).apply {
            setText("Здравствуйте, начинаю работать по вашей жалобе! // Приятной игры!")
            setTextColor(Color.LTGRAY)
            textSize = 11f
        }

        val btnAns = Button(this).apply {
            text = "Ответ (/ans)"
            textSize = 12f
            setOnClickListener {
                val id = etPlayerId.text.toString().trim()
                val msg = etAnsTemplate.text.toString().trim()
                if (id.isNotEmpty()) {
                    copyToClipboard("/ans $id $msg")
                } else {
                    Toast.makeText(this@OverlayService, "ID пустой!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val btnSp = Button(this).apply {
            text = "Слежка (/sp)"
            textSize = 12f
            setOnClickListener {
                val id = etPlayerId.text.toString().trim()
                if (id.isNotEmpty()) {
                    copyToClipboard("/sp $id")
                } else {
                    Toast.makeText(this@OverlayService, "ID пустой!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        expandedPanel.addView(etPlayerId)
        expandedPanel.addView(btnAns)
        expandedPanel.addView(btnSp)
        expandedPanel.addView(etAnsTemplate)

        floatingView.addView(headerRow)
        floatingView.addView(expandedPanel)

        btnToggle.setOnClickListener {
            expandedPanel.visibility = if (expandedPanel.visibility == View.GONE) View.VISIBLE else View.GONE
            windowManager.updateViewLayout(floatingView, params)
        }

        // Перетаскивание окна пальцем за кнопку ADM
        btnToggle.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isClick = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isClick = true
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) isClick = false
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(floatingView, params)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (isClick) v.performClick()
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(floatingView, params)
    }

    private fun scanScreenForId() {
        val image = imageReader?.acquireLatestImage()
        if (image == null) {
            Toast.makeText(this, "Не удалось получить кадр", Toast.LENGTH_SHORT).show()
            return
        }

        val planes = image.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * screenWidth

        val bitmap = Bitmap.createBitmap(
            screenWidth + rowPadding / pixelStride,
            screenHeight,
            Bitmap.Config.ARGB_8888
        )
        bitmap.copyPixelsFromBuffer(buffer)
        image.close()

        val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight)
        val inputImage = InputImage.fromBitmap(croppedBitmap, 0)

        recognizer.process(inputImage)
            .addOnSuccessListener { visionText ->
                val foundId = extractPlayerId(visionText.text)
                if (foundId != null) {
                    etPlayerId.setText(foundId)
                    expandedPanel.visibility = View.VISIBLE
                    Toast.makeText(this, "Найден ID: $foundId", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "ID не найден на экране", Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Ошибка OCR", Toast.LENGTH_SHORT).show()
            }
    }

    private fun extractPlayerId(text: String): String? {
        // Ищем формат Nick_Name[123] или Nick_Name (123)
        val nickPattern = Pattern.compile("[A-Za-z0-9_]{3,24}\\s*[\\[\\(\\{](\\d{1,4})[\\]\\)\\}]")
        val matcher = nickPattern.matcher(text)
        var lastId: String? = null
        while (matcher.find()) {
            lastId = matcher.group(1) // Берем последний (самый свежий внизу чата) ID
        }
        if (lastId != null) return lastId

        // Запасной вариант: любые цифры в квадратных скобках (кроме времени 12:34)
        val bracketPattern = Pattern.compile("\\[(\\d{1,4})\\]")
        val bMatcher = bracketPattern.matcher(text)
        while (bMatcher.find()) {
            lastId = bMatcher.group(1)
        }
        return lastId
    }

    private fun copyToClipboard(command: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("AdminCmd", command)
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, "Скопировано: $command", Toast.LENGTH_SHORT).show()
    }

    private fun startForegroundNotification() {
        val channelId = "admin_overlay_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Admin Helper", NotificationManager.IMPORTANCE_LOW)
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("Admin Helper активен")
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Admin Helper активен")
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .build()
        }
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        virtualDisplay?.release()
        mediaProjection?.stop()
        if (::floatingView.isInitialized) {
            windowManager.removeView(floatingView)
        }
    }
}
