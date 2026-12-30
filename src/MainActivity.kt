package com.disccompressor

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract as Docs
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.io.*
import java.security.MessageDigest
import com.disccompressor.engine.DiscCodec
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("config", MODE_PRIVATE) }
    private val maxCores = Runtime.getRuntime().availableProcessors()
    private fun cores() = prefs.getInt("cores", maxOf(1, maxCores / 2)).coerceIn(1, maxCores)
    private val colorNames = listOf("Azul", "Verde", "Roxo", "Laranja", "Vermelho")
    private val colors = intArrayOf(0xFF1565C0.toInt(), 0xFF2E7D32.toInt(), 0xFF6A1B9A.toInt(), 0xFFD84315.toInt(), 0xFFC62828.toInt())
    private fun theme() = prefs.getInt("theme", if (prefs.getBoolean("light", false)) 1 else 0)
    private fun light() = when (theme()) {
        1 -> true
        2 -> resources.configuration.uiMode and 0x30 != 0x20
        else -> false
    }
    private val hasYou = android.os.Build.VERSION.SDK_INT >= 31
    private fun you() = hasYou && prefs.getInt("color", 0) == colors.size
    @Suppress("DEPRECATION")
    private fun system(name: String, fallback: Int): Int {
        val id = resources.getIdentifier(name, "color", "android")
        return if (id != 0) resources.getColor(id) else fallback
    }
    private fun themed(name: String, lightValue: Long, darkValue: Long): Int {
        val value = (if (light()) lightValue else darkValue).toInt()
        return if (you()) system(name + (if (light()) "_L" else "_D"), value) else value
    }
    private fun accent() = if (you()) system("system_accent1_600", colors[0]) else colors[prefs.getInt("color", 0).coerceIn(0, colors.size - 1)]
    private val fg get() = if (light()) 0xFF15191F.toInt() else 0xFFFFFFFF.toInt()
    private val soft get() = if (light()) 0xFF4A5565.toInt() else 0xFFB8C5D8.toInt()
    private val back get() = if (you()) system(if (light()) "system_neutral1_50" else "system_neutral1_900", 0xFF10151F.toInt())
        else if (light()) 0xFFF5F6F8.toInt() else 0xFF10151F.toInt()
    private val card get() = if (you()) system(if (light()) "system_accent2_50" else "system_neutral1_800", 0xFF1B2333.toInt())
        else if (light()) 0xFFFFFFFF.toInt() else 0xFF1B2333.toInt()
    private val chip get() = if (you()) system(if (light()) "system_accent2_100" else "system_neutral2_700", 0xFF2A3448.toInt())
        else if (light()) 0xFFE4E8EF.toInt() else 0xFF2A3448.toInt()
    private var tab = 0
    private val levels = listOf(1, 3, 9, 19)
    private fun level() = prefs.getInt("level", 1).coerceIn(0, 3)
    private var interfaceTab = 0

    private var mode = 0      // 0 comprimir, 1 descomprimir, 2 verificar
    private var folder = false
    private var ext = "chd-cd"
    private var deleteAfter = false
    private var source: Uri? = null
    private var settingsOpen = false
    private val busy get() = Job.busy
    private var message: String get() = Job.message; set(v) { Job.message = v }
    private var percent: Int get() = Job.percent; set(v) { Job.percent = v }
    internal var status: TextView? = null
    internal var progress: ProgressBar? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        state?.let {
            mode = it.getInt("mode"); folder = it.getBoolean("folder"); ext = it.getString("ext") ?: "chd-cd"
            source = it.getString("source")?.let(Uri::parse); settingsOpen = it.getBoolean("settings")
        }
        Job.screen = this
        render()
    }

    override fun onConfigurationChanged(c: android.content.res.Configuration) {
        super.onConfigurationChanged(c)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        if (Job.screen === this) Job.screen = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(o: Bundle) {
        super.onSaveInstanceState(o)
        o.putInt("mode", mode); o.putBoolean("folder", folder); o.putString("ext", ext)
        o.putString("source", source?.toString()); o.putBoolean("settings", settingsOpen)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (settingsOpen) { settingsOpen = false; render() } else super.onBackPressed()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); setCornerRadius(dp(16).toFloat()) }
    private fun lp(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun label(value: String, size: Float, color: Int = fg) = TextView(this).apply { text = I18n.tr(value); textSize = size; setTextColor(color) }
    private fun button(value: String, color: Int, textColor: Int, action: () -> Unit) = Button(this).apply {
        text = I18n.tr(value); setAllCaps(false); setBackground(round(color)); setTextColor(textColor)
        isEnabled = !busy; setOnClickListener { action() }
    }

    /** Opções lado a lado; a escolhida fica destacada. */
    private fun segments(items: List<String>, selected: Int, choose: (Int) -> Unit) = LinearLayout(this).apply {
        items.forEachIndexed { i, t ->
            addView(button(t, if (i == selected) accent() else chip, if (i == selected) -1 else fg) { choose(i); render() },
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
            if (items.size > 3) (getChildAt(i) as Button).apply { textSize = 12f; setPadding(0, 0, 0, 0) }
        }
    }

    internal fun render() {
        I18n.load(this, prefs.getInt("lang", -1))
        window.decorView.setBackgroundColor(back)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(36), dp(16), dp(24)) }
        val header = LinearLayout(this).apply { setGravity(Gravity.CENTER_VERTICAL) }
        if (!settingsOpen) header.addView(ImageView(this).apply { setImageDrawable(applicationInfo.loadIcon(packageManager)) },
            LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(12) })
        header.addView(label(if (settingsOpen) "Configurações" else "Disc Compressor", 23f), LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button(if (settingsOpen) "✕" else "⚙", card, fg) { settingsOpen = !settingsOpen; render() }.apply { isEnabled = true },
            LinearLayout.LayoutParams(dp(52), dp(52)))
        root.addView(header)
        fun section(title: String, view: View) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setBackground(round(card)); setPadding(dp(10), dp(12), dp(10), dp(12))
            }
            box.addView(label(title, 14f, soft).apply { setPadding(dp(4), 0, 0, dp(8)) })
            box.addView(view); root.addView(box, lp(12))
        }
        status = null; progress = null
        fun note(text: String) = label(text, 13f, soft).apply { setPadding(dp(4), dp(8), dp(4), 0) }
        fun explained(view: View, text: String) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; addView(view); addView(note(text))
        }
        if (settingsOpen) {
            root.addView(segments(listOf("Interface", "Desempenho", "Status", "Sobre"), tab) { tab = it }, lp(12))
            if (tab == 0) {
                root.addView(segments(listOf("Cores", "Tema", "Idioma"), interfaceTab) { interfaceTab = it }, lp(12))
                if (interfaceTab == 0) {
                    val palette = LinearLayout(this)
                    colors.forEachIndexed { i, c ->
                        palette.addView(button(if (i == prefs.getInt("color", 0)) "✓" else "", c, -1) { prefs.edit().putInt("color", i).apply(); render() }
                            .apply { contentDescription = colorNames[i] },
                            LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
                    }
                    val material = button(if (you()) "✓  Material You" else "Material You", chip, fg) {
                        prefs.edit().putInt("color", colors.size).apply(); render()
                    }.apply { isEnabled = hasYou }
                    section("Cores do aplicativo", explained(LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL; addView(palette); addView(material, lp(10))
                    }, if (hasYou) "Material You usa as cores do papel de parede do aparelho." else "Material You exige Android 12 ou mais novo."))
                } else if (interfaceTab == 2) {
                    val current = prefs.getInt("lang", -1)
                    section("Idioma", LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        (listOf("Sistema") + I18n.names).forEachIndexed { i, name ->
                            val on = i - 1 == current
                            addView(button(if (on) "✓  $name" else name, if (on) accent() else chip, if (on) -1 else fg) {
                                prefs.edit().putInt("lang", i - 1).apply(); render()
                            }, lp(6))
                        }
                    })
                } else section("Modo escuro e claro", explained(
                    segments(listOf("Escuro", "Claro", "Sistema"), theme()) { prefs.edit().putInt("theme", it).apply() },
                    "Sistema acompanha o tema escolhido no Android."))
            } else if (tab == 1) {
            val count = label("${cores()} / $maxCores", 18f)
            val bar = SeekBar(this).apply {
                max = maxCores - 1; this.progress = cores() - 1
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, v: Int, user: Boolean) {
                        if (user) { prefs.edit().putInt("cores", v + 1).apply(); count.text = "${v + 1} / $maxCores" }
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            section("Núcleos usados na compressão", LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; addView(count); addView(bar, lp(8))
            })
                root.addView(note("Os núcleos valem para o CHD. CSO e ZSO usam um só."))
            } else if (tab == 3) {
                section("Sobre", label("Disc Compressor 2.5\nDesenvolvido por: Yorimh", 16f))
                root.addView(button("Abrir GitHub", accent(), -1) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Yorimh"))) }
                }.apply { isEnabled = true }, lp(12))
                section("Créditos", label("• chdman 0.289 (MAME)\n• Zstandard, zlib, LZMA, FLAC\n• Disc-Compressor-Android (CSO/ZSO)", 14f))
            } else {
                val power = getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
                val free = android.os.Build.VERSION.SDK_INT < 33 ||
                    checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED
                val unrestricted = power.isIgnoringBatteryOptimizations(packageName)
                section("Status de serviço", label(
                    "Serviço: " + (if (busy) "em execução ($percent%)" else "parado (nada sendo processado)") +
                    "\nNotificações: " + (if (free) "permitidas" else "bloqueadas") +
                    "\nBateria: " + (if (unrestricted) "sem restrições" else "otimizada (pode encerrar o app)") +
                    "\nEspaço livre: %.1f GB".format(cacheDir.usableSpace / 1073741824.0) +
                    "\nVersão: 2.5", 16f))
                root.addView(button("Abrir ajustes de bateria", chip, fg) {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }.apply { isEnabled = true }, lp(12))
            }
        } else {
            section("O que fazer", explained(segments(listOf("Comprimir", "Extrair", "Verificar"), mode) { if (mode != it) { mode = it; if (it != 0) multi = false; reset() } },
                listOf("Gera CHD, CSO, ZSO ou WBFS.", "Extrai CHD, CSO, ZSO (PS1, PS2, PSP e outros) e WBFS (Wii).", "Confere CHD, CSO ou ZSO, sem alterar nada.")[mode]))
            section("Onde", explained(segments(listOf("Arquivos", "Pasta inteira", "Multidisco"), if (multi) 2 else if (folder) 1 else 0) {
                if (it != (if (multi) 2 else if (folder) 1 else 0)) {
                    folder = it == 1; multi = it == 2; reset()
                    if (multi) { mode = 0; if (ext != "pbp") ext = "chd-cd" }
                }
            },
                if (multi) "CHD com lista .m3u (PS1, Saturn, Sega CD, 3DO, PC Engine) ou um PBP (PS1). Selecione os discos e suas faixas." else "Em CUE ou GDI, as faixas precisam estar junto."))
            if (mode == 0) {
                val formats = listOf(
                    Triple("chd-cd", "💿  CHD de CD", "PS1 · PS2 · Dreamcast · Saturn · Sega CD · 3DO · Neo Geo CD · PC Engine CD"),
                    Triple("chd-dvd", "📀  CHD de DVD", "PSP"),
                    Triple("cso", "🗜  CSO", "PSP · PS2"),
                    Triple("zso", "⚡  ZSO", "PSP · PS2"),
                    Triple("wbfs", "🎮  WBFS", "Wii"),
                    Triple("pbp", "📦  PBP", "PS1 (emuladores)"))
                section("Escolha pelo console", LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    formats.filter { !multi || it.first == "chd-cd" || it.first == "pbp" }.forEach { (id, title, consoles) ->
                        val on = id == ext
                        addView(button(title + "\n" + consoles, chip, fg) { ext = id; render() }.apply {
                            if (on) setBackground(round(chip).apply { setStroke(dp(2), accent()) })
                        }, lp(8))
                    }
                })
                if (ext != "zso" && ext != "wbfs" && ext != "pbp") section("Nível de compressão", explained(
                    segments(listOf("Rápido", "Normal", "Alto", "Máximo"), prefs.getInt("level4", 3)) { prefs.edit().putInt("level4", it).apply() },
                    "Máximo gera arquivos menores, mas demora mais."))
                section("Depois de comprimir", explained(CheckBox(this).apply {
                    text = I18n.tr("Apagar o original (após conferir)"); setTextColor(fg); isChecked = deleteAfter; isEnabled = !busy
                    buttonTintList = ColorStateList.valueOf(accent())
                    setOnCheckedChangeListener { _, v -> deleteAfter = v }
                }, "Extrai de volta e compara. Se houver diferença, o original é mantido."))
            }
            val picked = if (folder) source?.let { "Pasta: " + Docs.getTreeDocumentId(it).substringAfterLast(':') }
                else if (selected.isEmpty()) null else if (multi) null else selected.joinToString("\n") { displayName(it) }
            section("Seleção", LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                if (picked != null) addView(label(picked, 15f).apply { setPadding(dp(4), 0, 0, dp(8)) })
                if (multi) discs().forEachIndexed { i, uri ->
                    addView(LinearLayout(this@MainActivity).apply {
                        addView(label("Disco ${i + 1}: ${displayName(uri)}", 14f), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(button("▲", chip, fg) { moveUp(i) }, LinearLayout.LayoutParams(dp(48), dp(44)))
                    })
                }
                addView(button(if (folder) "📁  Escolher pasta" else "📄  Escolher arquivo", chip, fg) { pick() })
            })
            root.addView(button("Iniciar", accent(), -1) { begin() }.apply { isEnabled = !busy && (if (folder) source != null else selected.isNotEmpty()); alpha = if (isEnabled) 1f else 0.4f }, lp(16))
            status = label(message, 14f, soft).also { root.addView(it, lp(14)) }
            if (busy) root.addView(button("Cancelar", chip, fg) { Job.cancel = true; show("Cancelando...") }
                .apply { isEnabled = true }, lp(10))
            progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; this.progress = percent; progressTintList = ColorStateList.valueOf(accent())
            }.also { root.addView(it, lp(8)) }
        }
        val y = if (scrollSettings == settingsOpen) scroll?.scrollY ?: 0 else 0
        scrollSettings = settingsOpen
        val view = ScrollView(this).apply { addView(root) }
        scroll = view
        setContentView(view)
        view.post { view.scrollTo(0, y) }
    }

    private var scroll: ScrollView? = null
    private var scrollSettings = false
    private var multi = false
    private var selected = listOf<Uri>()
    private fun reset() { source = null; selected = emptyList(); percent = 0; message = "Escolha um arquivo ou uma pasta." }

    private fun pick() {
        val intent = if (folder) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, 1)
    }

    private fun displayName(uri: Uri): String =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "disco"

    private fun discs() = selected.filter { displayName(it).substringAfterLast('.').lowercase() in listOf("cue", "gdi", "iso") }

    private fun moveUp(i: Int) {
        if (i == 0 || busy) return
        val d = discs().toMutableList()
        java.util.Collections.swap(d, i, i - 1)
        selected = d + selected.filter { it !in d }
        render()
    }

    private fun begin() {
        if (multi && discs().size < 2) { message = "Selecione pelo menos 2 discos."; render(); return }
        if (mode != 2 && !folder) startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 2) else run(source, null)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == 1) {
            if (folder) source = data.data else {
                val clip = data.clipData
                selected = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
                if (multi) selected = selected.sortedBy { displayName(it).lowercase() }
            }
            percent = 0; message = "Pronto para iniciar."; render()
        } else data.data?.let { run(source, it) }
    }

    private var notified = 0L
    private fun show(text: String, p: Int = percent) {
        message = text; percent = p
        val now = System.currentTimeMillis()
        if (busy && now - notified > 700) { notified = now; WorkService.update(applicationContext, I18n.tr(text), p) }
        runOnUiThread { Job.screen?.let { it.status?.text = I18n.tr(Job.message); it.progress?.progress = Job.percent } }
    }

    private fun stoppable(stream: InputStream): InputStream = object : FilterInputStream(stream) {
        override fun read(): Int { Job.checkCancel(); return super.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int { Job.checkCancel(); return super.read(b, off, len) }
    }

    private fun open(uri: Uri): InputStream =
        stoppable(contentResolver.openInputStream(uri) ?: error("não foi possível abrir"))

    private fun sha(stream: InputStream): ByteArray = stream.use {
        val d = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(1 shl 16)
        while (true) { val n = it.read(b); if (n < 0) break; d.update(b, 0, n) }
        d.digest()
    }

    private fun copyIn(uri: Uri, name: String): File = File(File(cacheDir, "w"), name.replace('/', '_')).also { f ->
        open(uri).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 20) } }
    }

    private fun chd(tag: String, vararg args: String): String {
        val pb = ProcessBuilder(listOf(applicationInfo.nativeLibraryDir + "/libchdman.so") + args)
            .directory(File(cacheDir, "w")).redirectErrorStream(true)
        pb.environment()["GLIBC_TUNABLES"] = "glibc.pthread.rseq=0"
        val process = pb.start()
        val log = StringBuffer()
        val reader = thread {
            runCatching { process.inputStream.reader().use { r ->
                val b = CharArray(512)
                while (true) {
                    val n = r.read(b); if (n < 0) break
                    log.append(b, 0, n); if (log.length > 4000) log.delete(0, log.length - 2000)
                    val line = String(b, 0, n).trim()
                    val p = Regex("([0-9]+)\\.[0-9]% complete").find(line)
                    if (p != null) show(tag + line.takeLast(50), p.groupValues[1].toInt())
                }
            } }
        }
        while (true) {
            try { process.exitValue(); break } catch (e: IllegalThreadStateException) {
                if (Job.cancel) { process.destroy(); Job.checkCancel() }
                Thread.sleep(200)
            }
        }
        reader.join()
        check(process.exitValue() == 0) { "chdman (${process.exitValue()}): " + log.toString().trim().takeLast(160) }
        return log.toString()
    }

    private fun codec(tag: String) = object : DiscCodec.Progress {
        var last = -1
        override fun update(done: Long, total: Long) { val p = (done * 100 / total).toInt(); if (p != last) { last = p; show("$tag$p%", p) } }
        override fun cancelled() = Job.cancel
    }

    private fun sheetFiles(sheet: File): List<String> =
        if (sheet.extension.lowercase() == "cue")
            Regex("FILE\\s+(?:\"([^\"]+)\"|(\\S+))", RegexOption.IGNORE_CASE).findAll(sheet.readText()).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        else sheet.readLines().drop(1).mapNotNull { Regex("\\d+\\s+\\d+\\s+\\d+\\s+\\d+\\s+(?:\"([^\"]+)\"|(\\S+))").find(it.trim())?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } } }

    /** Converte um disco dentro do cache e copia o resultado para a pasta de saída. */
    private fun process(name: String, files: Map<String, Uri>, tree: Uri?, existing: HashSet<String>, m: Int, format: String, delete: Boolean, threads: Int): String {
        val work = File(cacheDir, "w"); work.deleteRecursively(); work.mkdirs()
        val created = ArrayList<Uri>()
        var ok = false
        try {
            val uri = files.getValue(name.lowercase())
            val kind = name.substringAfterLast('.').lowercase()
            val base = name.substringBeforeLast('.')
            val tag = "$name: "
            show(tag + "Copiando...", 0)
            val input = copyIn(uri, name)
            if (kind == "cue" || kind == "gdi") for (track in sheetFiles(input))
                copyIn(files[track.lowercase()] ?: error("falta a faixa $track"), track)
            val copied = work.list()!!.toSet()
            val pack = m == 0
            val target = "$base.${if (format.startsWith("chd")) "chd" else format}"
            if (pack && target.lowercase() in existing) return "pulado, a saída já existe"
            if (m == 2) {
                if (kind == "chd") chd(tag, "verify", "-i", input.name)
                else FileInputStream(input).channel.use { DiscCodec.decompress(it, null, codec(tag)) }
                ok = true; return "concluído"
            }
            if (pack && format == "wbfs") {
                Wbfs.fromIso(input, File(work, target)) { Job.checkCancel(); show("$tag$it%", it) }
            } else if (pack && format.startsWith("chd")) {
                val level = prefs.getInt("level4", 3)
                val codecs = if (format == "chd-cd") listOf("cdzl", "cdzl,cdfl", "cdlz,cdzl", "cdlz,cdzl,cdfl")[level]
                    else listOf("zlib", "zlib,huff,flac", "lzma,zlib", "lzma,zlib,huff,flac")[level]
                if (format == "chd-cd") chd(tag, "createcd", "-c", codecs, "-np", "$threads", "-i", input.name, "-o", target)
                else chd(tag, "createdvd", "-c", codecs, "-hs", "2048", "-np", "$threads", "-i", input.name, "-o", target)
                chd(tag, "verify", "-i", target)
            } else if (kind == "pbp") {
                Pbp.extract(input, work, base) { Job.checkCancel(); show("$tag$it%", it) }
            } else if (kind == "wbfs") {
                Wbfs.toIso(input, File(work, "$base.iso")) { Job.checkCancel(); show("$tag$it%", it) }
            } else if (kind == "chd") {
                val info = chd(tag, "info", "-i", input.name)
                if ("Tag='DVD '" in info) chd(tag, "extractdvd", "-i", input.name, "-o", "$base.iso")
                else if ("Tag='CHGD'" in info) chd(tag, "extractcd", "-i", input.name, "-o", "$base.gdi")
                else chd(tag, "extractcd", "-i", input.name, "-o", "$base.cue", "-ob", "$base.bin")
            } else {
                FileInputStream(input).channel.use { i ->
                    RandomAccessFile(File(work, if (pack) target else "$base.iso"), "rw").channel.use { o ->
                        if (pack) DiscCodec.compress(i, o, DiscCodec.Format.valueOf(format.uppercase()), codec(tag))
                        else DiscCodec.decompress(i, o, codec(tag))
                    }
                }
            }
            val outputs = work.listFiles()!!.filter { it.name !in copied }
            check(outputs.none { it.name.lowercase() in existing }) { "a saída já existe" }
            val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
            for (f in outputs) {
                val doc = Docs.createDocument(contentResolver, parent, "application/octet-stream", f.name) ?: error("não foi possível criar a saída")
                created.add(doc)
                contentResolver.openOutputStream(doc, "wt")!!.use { o -> stoppable(f.inputStream()).use { it.copyTo(o, 1 shl 20) } }
                existing.add(f.name.lowercase())
            }
            ok = true
            var summary = "concluído"
            if (pack) summary += " · %.1f MB → %.1f MB".format(work.listFiles()!!.filter { it.name in copied }.sumOf { it.length() } / 1048576.0, outputs.sumOf { it.length() } / 1048576.0)
            if (!delete) return summary
            if (kind == "cue" || kind == "gdi") return try {
                val tracks = sheetFiles(input)
                val sheetName = if (kind == "gdi") "back.gdi" else "back.cue"
                if (kind == "gdi") chd(tag, "extractcd", "-i", target, "-o", sheetName)
                else chd(tag, "extractcd", "-i", target, "-o", sheetName, "-ob", "back.bin")
                val back = if (kind == "gdi") sheetFiles(File(work, sheetName)) else listOf("back.bin")
                fun joined(names: List<String>) = sha(java.io.SequenceInputStream(java.util.Collections.enumeration(names.map { File(work, it).inputStream() })))
                check(joined(tracks).contentEquals(joined(back))) { "as faixas extraídas não são idênticas" }
                (tracks + name).distinct().forEach { check(Docs.deleteDocument(contentResolver, files.getValue(it.lowercase()))) { "o sistema recusou" } }
                "$summary, original apagado"
            } catch (e: Exception) { "comprimido, original mantido (${e.message})" }
            if (kind != "iso") return summary
            return try {
                val back = File(work, "back.iso")
                val made = File(work, target)
                if (format.startsWith("chd")) chd(tag, "extractdvd".takeIf { format == "chd-dvd" } ?: error("CHD CD: não comparável"), "-i", target, "-o", back.name)
                else FileInputStream(made).channel.use { i -> RandomAccessFile(back, "rw").channel.use { o -> DiscCodec.decompress(i, o, codec(tag)) } }
                check(sha(back.inputStream()).contentEquals(sha(open(uri)))) { "o conteúdo não confere" }
                check(Docs.deleteDocument(contentResolver, uri)) { "o sistema recusou" }
                "$summary, original apagado"
            } catch (e: Exception) { "comprimido, original mantido (${e.message})" }
        } finally {
            if (!ok) created.forEach { runCatching { Docs.deleteDocument(contentResolver, it) } }
            work.deleteRecursively()
        }
    }

    private val discTag = Regex("\\s*[(\\[](disc|disk|cd)\\s*\\d+[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private fun game(name: String) = name.substringBeforeLast('.').replace(discTag, "")

    private fun write(tree: Uri, file: String, existing: HashSet<String>, data: InputStream) {
        check(file.lowercase() !in existing) { "a saída já existe" }
        val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        val doc = Docs.createDocument(contentResolver, parent, "application/octet-stream", file) ?: error("não foi possível criar a saída")
        try { contentResolver.openOutputStream(doc, "wt")!!.use { o -> stoppable(data).use { it.copyTo(o, 1 shl 20) } } }
        catch (e: Exception) { Docs.deleteDocument(contentResolver, doc); throw e }
        existing.add(file.lowercase())
    }

    private fun packPbp(discs: List<String>, files: Map<String, Uri>, tree: Uri, existing: HashSet<String>): String {
        val work = File(cacheDir, "w"); work.deleteRecursively(); work.mkdirs()
        try {
            val cues = discs.map { name ->
                show("$name: Copiando...", 0)
                val cue = copyIn(files.getValue(name.lowercase()), name)
                for (track in sheetFiles(cue)) copyIn(files[track.lowercase()] ?: error("falta a faixa $track"), track)
                cue
            }
            val target = File(work, game(discs[0]) + ".pbp")
            Pbp.create(cues, target) { Job.checkCancel(); show("${target.name}: $it%", it) }
            write(tree, target.name, existing, target.inputStream())
            return "concluído"
        } finally { work.deleteRecursively() }
    }

    private fun listFolder(tree: Uri): LinkedHashMap<String, Pair<String, Uri>> {
        val map = LinkedHashMap<String, Pair<String, Uri>>()
        contentResolver.query(Docs.buildChildDocumentsUriUsingTree(tree, Docs.getTreeDocumentId(tree)),
            arrayOf(Docs.Document.COLUMN_DOCUMENT_ID, Docs.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            while (it.moveToNext()) map[it.getString(1).lowercase()] = Pair(it.getString(1), Docs.buildDocumentUriUsingTree(tree, it.getString(0)))
        }
        return map
    }

    private fun run(input: Uri?, output: Uri?) {
        if (busy) return
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        val batch = folder; val picked = selected; val many = multi
        DiscCodec.level = listOf(1, 6, 8, 9)[prefs.getInt("level4", 3)]
        val m = mode; val format = ext; val delete = deleteAfter && m == 0; val threads = cores()
        Job.busy = true; Job.cancel = false; percent = 0; message = "Processando..."
        val service = Intent(applicationContext, WorkService::class.java)
        startService(service)
        render()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread {
            val result = try {
                val sources = if (batch) listFolder(input!!) else LinkedHashMap<String, Pair<String, Uri>>().also { map ->
                    picked.forEach { val n = displayName(it); map[n.lowercase()] = Pair(n, it) }
                }
                val out = if (batch) input else output
                val existing = if (out == null) HashSet<String>() else HashSet(listFolder(out).keys)
                val wanted = if (m == 0 && format == "pbp") listOf("cue") else if (m == 0 && format == "wbfs") listOf("iso") else if (m == 1) listOf("chd", "cso", "zso", "wbfs", "pbp") else if (m == 2) listOf("chd", "cso", "zso") else if (format == "chd-cd") listOf("cue", "gdi", "iso") else listOf("iso")
                val names = sources.values.map { it.first }.filter { it.substringAfterLast('.').lowercase() in wanted }
                val report = StringBuilder()
                val all = sources.mapValues { it.value.second }
                if (m == 0 && format == "pbp") for ((title, discs) in (if (many) mapOf(game(names.firstOrNull() ?: "jogo") to names) else names.groupBy { game(it) })) {
                    if (Job.cancel) break
                    val line = try { packPbp(if (many) names else discs.sorted(), all, out!!, existing) } catch (e: Exception) { "Falha: ${e.message}" }
                    report.append("• $title (${discs.size} CD): $line\n")
                } else for (name in names) {
                    if (Job.cancel) { report.append("Cancelado\n"); break }
                    val line = try { process(name, sources.mapValues { it.value.second }, out, existing, m, format, delete, threads) }
                        catch (e: Exception) { if (Job.cancel) "Cancelado" else "Falha: ${e.message}" }
                    report.append("• $name: $line\n")
                }
                // lista M3U para jogos de vários discos
                if (m == 0 && format != "pbp" && out != null && !Job.cancel) {
                    val suffix = if (format.startsWith("chd")) "chd" else format
                    for ((title, discs) in (if (many) mapOf(game(names.firstOrNull() ?: "jogo") to names) else names.filter { discTag.containsMatchIn(it) }.groupBy { game(it) }.mapValues { it.value.sorted() })) {
                        val made = discs.map { it.substringBeforeLast('.') + "." + suffix }
                        if (made.size > 1 && made.all { it.lowercase() in existing } && "$title.m3u".lowercase() !in existing) {
                            write(out, "$title.m3u", existing, made.joinToString("\n").byteInputStream())
                            report.append("• $title.m3u: concluído\n")
                        }
                    }
                }
                if (names.isEmpty()) "Nenhum arquivo compatível nesta pasta." else report.toString()
            } catch (e: Throwable) { "Falha: ${e.message ?: "erro desconhecido"}" }
            runOnUiThread {
                Job.busy = false; Job.message = result; Job.percent = if (Job.cancel) 0 else 100
                applicationContext.stopService(service)
                Job.screen?.let { it.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); it.render() }
            }
        }
    }
}
