package com.mcserverdroid

import android.Manifest
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.mcserverdroid.doctor.CompatibilityDoctor
import com.mcserverdroid.doctor.Diagnostic
import com.mcserverdroid.runtime.ProotRuntime
import com.mcserverdroid.runtime.RuntimeSpec
import com.mcserverdroid.system.PermissionGate
import com.mcserverdroid.system.StorageRouter
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var reportContainer: LinearLayout
    private lateinit var outputView: TextView
    private lateinit var javaButton: Button
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = getString(R.string.p0_title)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, 24)
        }

        reportContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        javaButton = Button(this).apply {
            text = "运行 java -version（首次需下载 JRE 约 111MB）"
            setOnClickListener { runJavaVersion() }
        }

        outputView = TextView(this).apply {
            text = "运行时输出将显示在这里"
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(0, 16, 0, 16)
        }

        val button = Button(this).apply {
            text = getString(R.string.p0_request_permissions)
            setOnClickListener { requestMissingPermissions() }
        }

        container.addView(title)
        container.addView(reportContainer)
        container.addView(javaButton)
        container.addView(outputView)
        container.addView(button)

        setContentView(ScrollView(this).apply { addView(container) })
        refreshReport()
    }

    override fun onResume() {
        super.onResume()
        refreshReport()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private fun refreshReport() {
        reportContainer.removeAllViews()
        CompatibilityDoctor.diagnose(this).forEach { d ->
            val (mark, color) = when (d.level) {
                Diagnostic.Level.OK -> "[OK]   " to Color.rgb(32, 110, 56)
                Diagnostic.Level.WARN -> "[WARN] " to Color.rgb(176, 96, 16)
                Diagnostic.Level.BLOCKER -> "[STOP] " to Color.rgb(180, 40, 40)
            }
            reportContainer.addView(
                TextView(this).apply {
                    text = "$mark${d.title}：${d.detail}"
                    setTextColor(color)
                    textSize = 14f
                    setPadding(0, 8, 0, 8)
                    gravity = Gravity.START
                },
            )
        }
    }

    private fun runJavaVersion() {
        javaButton.isEnabled = false
        outputView.text = "准备运行时..."
        val runtime = ProotRuntime()
        executor.execute {
            val sb = StringBuilder()
            try {
                runtime.prepare(this) { line ->
                    runOnUiThread { outputView.text = sb.toString().trimEnd() + "\n" + line }
                    sb.append(line).append('\n')
                }
                val result = runtime.exec(
                    this,
                    RuntimeSpec(
                        command = listOf(ProotRuntime.JAVA_BIN, "-version"),
                        cwd = File(StorageRouter.runtimeDir(this), "home"),
                    ),
                )
                sb.append("\nexitCode=").append(result.exitCode).append('\n')
                if (result.stdout.isNotBlank()) sb.append("stdout:\n").append(result.stdout)
                if (result.stderr.isNotBlank()) sb.append("stderr:\n").append(result.stderr)
            } catch (e: Exception) {
                sb.append("\n异常：").append(e.javaClass.simpleName).append(": ").append(e.message)
            }
            runOnUiThread {
                outputView.text = sb.toString().trimEnd()
                javaButton.isEnabled = true
            }
        }
    }

    private fun requestMissingPermissions() {
        val missing = PermissionGate.missing(this)
        val notifications = mutableListOf<String>()
        val others = mutableListOf<String>()
        missing.forEach {
            if (it == Manifest.permission.POST_NOTIFICATIONS) notifications += it else others += it
        }
        if (notifications.isNotEmpty()) {
            requestPermissions(notifications.toTypedArray(), REQ_PERMISSIONS)
        }
        if (others.isNotEmpty()) {
            requestPermissions(others.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) refreshReport()
    }

    companion object {
        private const val REQ_PERMISSIONS = 2001
    }
}
