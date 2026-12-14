package com.fnfio.bot

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 40)
        }

        root.addView(TextView(this).apply {
            text = "fnfio — автобот для FNF"
            textSize = 24f
        })

        status = TextView(this).apply { textSize = 15f; setPadding(0, 24, 0, 24) }
        root.addView(status)

        fun button(t: String, onClick: () -> Unit) {
            root.addView(Button(this).apply {
                text = t
                setOnClickListener { onClick() }
            })
        }

        button("1. Включить службу доступа fnfio") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        button("2. Разрешить захват экрана") {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }
        button("Остановить захват экрана") {
            stopService(Intent(this, CaptureService::class.java))
            status.postDelayed({ refresh() }, 500)
        }
        button("Сбросить настройки") {
            Config(this).reset()
            Bot.configChanged()
        }

        root.addView(TextView(this).apply {
            textSize = 14f
            setPadding(0, 32, 0, 0)
            text = """
                Как пользоваться:
                1. Включи службу доступа (шаг 1) и разреши захват экрана (шаг 2).
                2. Открой FNF. Поверх игры появится панель: ✥ — перетащить, ▶ СТАРТ — вкл/выкл бота, ⚙ — настройка.
                3. Запусти песню и во время неё нажми 🎯 (автонастройка): 6 секунд бот смотрит на ноты и сам находит дорожки, направление нот, линию рецепторов и кнопки управления. Играй сам, попадая в ноты — так линия рецепторов определяется точнее.
                4. После автонастройки откроется ⚙ с метками: белые кружки должны стоять на серых стрелках, красные кресты — на кнопках. Если что-то не так, поправь ползунками.
                5. Закрой ⚙, запусти песню и нажми ▶ СТАРТ.
                6. Если бот опаздывает или спешит — меняй «Компенсацию задержки».
            """.trimIndent()
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val acc = if (BotAccessibilityService.instance != null) "включена ✓" else "выключена ✗"
        val cap = if (CaptureService.instance != null) "работает ✓" else "не запущен ✗"
        status.text = "Служба доступа: $acc\nЗахват экрана: $cap"
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java)
                .putExtra(CaptureService.EXTRA_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            status.postDelayed({ refresh() }, 800)
        }
    }

    companion object {
        private const val REQ_CAPTURE = 42
    }
}
