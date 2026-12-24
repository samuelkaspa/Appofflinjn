package com.meuapp.launcher

import android.app.*
import android.content.*
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    private lateinit var lista: LinearLayout
    private val pasta by lazy { File(filesDir, "apks").apply { mkdirs() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val botao = Button(this).apply {
            text = "Selecionar APK"
            setOnClickListener {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*")
                startActivityForResult(i, 1)
            }
        }
        val tela = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(botao)
            addView(lista)
        }
        setContentView(ScrollView(this).apply { addView(tela) })
    }

    override fun onResume() {
        super.onResume()
        atualizar()
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (req != 1 || res != RESULT_OK) return
        aviso("Copiando arquivo...")
        Thread {
            val temp = File(cacheDir, "temp.apk")
            try {
                contentResolver.openInputStream(uri)!!.use { e ->
                    temp.outputStream().use { e.copyTo(it) }
                }
                val info = ler(temp)
                if (info == null) {
                    aviso("APK inválido ou incompatível com este Android")
                } else {
                    temp.copyTo(File(pasta, info.packageName + ".apk"), true)
                    runOnUiThread { atualizar() }
                }
            } catch (e: Exception) {
                aviso("Erro: ${e.message}")
            } finally {
                temp.delete()
            }
        }.start()
    }

    private fun ler(f: File): PackageInfo? =
        packageManager.getPackageArchiveInfo(f.path, 0)?.also {
            it.applicationInfo?.sourceDir = f.path
            it.applicationInfo?.publicSourceDir = f.path
        }

    private fun atualizar() {
        lista.removeAllViews()
        pasta.listFiles()?.forEach { f ->
            val info = ler(f) ?: return@forEach
            val app = info.applicationInfo ?: return@forEach
            val minimo = if (Build.VERSION.SDK_INT >= 24) app.minSdkVersion else 0
            val instalado = try {
                packageManager.getPackageInfo(info.packageName, 0)
            } catch (e: Exception) { null }
            val pronto = instalado != null && instalado.versionName == info.versionName
            val item = Button(this).apply {
                isAllCaps = false
                text = "${app.loadLabel(packageManager)} ${info.versionName}\n" +
                    "Android mínimo (API): $minimo | o seu: ${Build.VERSION.SDK_INT}\n" +
                    if (pronto) "Toque para JOGAR" else "Toque para INSTALAR"
                setOnClickListener {
                    val abrir = packageManager.getLaunchIntentForPackage(info.packageName)
                    if (pronto && abrir != null) startActivity(abrir) else instalar(f)
                }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Remover da lista?")
                        .setPositiveButton("Sim") { _, _ -> f.delete(); atualizar() }
                        .setNegativeButton("Não", null)
                        .show()
                    true
                }
            }
            lista.addView(item)
        }
    }

    private fun instalar(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            aviso("Permita a instalação e volte ao app")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")))
            return
        }
        Thread {
            try {
                val instalador = packageManager.packageInstaller
                val id = instalador.createSession(PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL))
                instalador.openSession(id).use { s ->
                    s.openWrite("jogo", 0, f.length()).use { saida ->
                        f.inputStream().use { it.copyTo(saida) }
                        s.fsync(saida)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val volta = PendingIntent.getActivity(this, id,
                        Intent(this, MainActivity::class.java), flags)
                    s.commit(volta.intentSender)
                }
            } catch (e: Exception) {
                aviso("Erro: ${e.message}")
            }
        }.start()
    }

    @Suppress("DEPRECATION")
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { startActivity(it) }
            PackageInstaller.STATUS_SUCCESS -> { aviso("Instalado!"); atualizar() }
            -999 -> {}
            else -> aviso("Falhou: " +
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }

    private fun aviso(t: String) =
        runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }
}
