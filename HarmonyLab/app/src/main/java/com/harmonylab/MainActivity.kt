package com.harmonylab

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private lateinit var composer: ComposerView
    private lateinit var modeButton: Button
    private lateinit var playButton: Button
    private lateinit var bpmText: TextView
    private lateinit var gridButton: Button
    private lateinit var snapButton: Button
    private lateinit var loopButton: Button
    private lateinit var followButton: Button
    private lateinit var projectLabel: TextView
    private lateinit var harmonizeButton: Button

    private var loopOn = false
    private var followOn = false
    private var expanded = false
    private var bpm = 120
    private var gridIdx = 2
    private var snapOn = true
    private val gridLabels = arrayOf("1/4", "1/8", "1/16", "1/32")
    private val gridSteps = floatArrayOf(1f, 0.5f, 0.25f, 0.125f)
    private val repeatHandler = Handler(Looper.getMainLooper())

    // Proyecto actual
    private var currentName: String? = null
    private var savedSig = 0
    private var pendingReplace = true

    private val REQ_MIDI = 4101

    private val bg = Color.rgb(14, 17, 26)
    private val accent = Color.rgb(88, 150, 255)
    private val panel = Color.rgb(36, 43, 62)
    private val danger = Color.rgb(220, 80, 80)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun paintButton(b: Button, color: Int) {
        b.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(color)
        }
    }

    private fun styledButton(label: String, color: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            stateListAnimator = null
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(44)
            minimumHeight = dp(44)
            setPadding(dp(4), 0, dp(4), 0)
            paintButton(this, color)
            setOnClickListener { onClick() }
        }

    private fun changeBpm(delta: Int) {
        bpm = (bpm + delta).coerceIn(40, 240)
        bpmText.text = "$bpm BPM"
        composer.bpm = bpm
    }

    private fun repeatButton(label: String, delta: Int): Button {
        val b = styledButton(label, panel) {}
        b.textSize = 20f
        val repeat = object : Runnable {
            override fun run() {
                changeBpm(delta)
                repeatHandler.postDelayed(this, 70)
            }
        }
        b.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    changeBpm(delta)
                    repeatHandler.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    repeatHandler.removeCallbacks(repeat)
                }
            }
            true
        }
        return b
    }

    private fun weight(w: Float) = LinearLayout.LayoutParams(0, dp(44), w).apply {
        leftMargin = dp(3); rightMargin = dp(3)
    }

    // ---------- Ajustes y estado del proyecto ----------
    private fun updateSnapLoopButtons() {
        snapButton.text = if (snapOn) "Imán: SÍ" else "Imán: NO"
        paintButton(snapButton, if (snapOn) accent else panel)
        loopButton.text = if (loopOn) "Loop: SÍ" else "Loop: NO"
        paintButton(loopButton, if (loopOn) accent else panel)
    }

    private fun applySettings(b: Int, g: Int, snap: Boolean, lp: Boolean) {
        bpm = b.coerceIn(40, 240)
        bpmText.text = "$bpm BPM"
        composer.bpm = bpm
        gridIdx = g.coerceIn(0, gridLabels.size - 1)
        gridButton.text = "Rejilla " + gridLabels[gridIdx]
        composer.gridStep = gridSteps[gridIdx]
        snapOn = snap
        composer.snapOn = snapOn
        loopOn = lp
        composer.loop = loopOn
        updateSnapLoopButtons()
    }

    private fun currentSig(): Int {
        var h = composer.contentSig()
        h = h * 31 + bpm
        h = h * 31 + gridIdx
        h = h * 31 + (if (snapOn) 1 else 0)
        h = h * 31 + (if (loopOn) 1 else 0)
        return h
    }

    private fun refreshTitle() {
        val dirty = currentSig() != savedSig
        projectLabel.text = (currentName ?: "Sin título") + (if (dirty) "  •" else "")
    }

    private fun captureData() =
        ProjectData(bpm, gridIdx, snapOn, loopOn, composer.getKey(), composer.notesSnapshot())

    private fun applyData(d: ProjectData) {
        composer.stop()
        composer.loadNotes(d.notes, true)
        composer.setKey(d.key)
        applySettings(d.bpm, d.gridIdx, d.snapOn, d.loop)
    }

    // ---------- Diálogos ----------
    private fun askName(initial: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Nombre del proyecto"
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("Guardar proyecto")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> toast("Escribe un nombre")
                    name.length > 40 -> toast("El nombre es muy largo (máximo 40 letras)")
                    name == ProjectStore.AUTOSAVE -> toast("Ese nombre no está disponible")
                    else -> onOk(name)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirm(msg: String, okLabel: String, onOk: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton(okLabel) { _, _ -> onOk() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveWithName(name: String, after: (() -> Unit)?) {
        val commit = {
            if (ProjectStore.save(this, name, captureData())) {
                currentName = name
                savedSig = currentSig()
                refreshTitle()
                toast("Proyecto guardado")
                after?.invoke()
            } else {
                toast("No se pudo guardar")
            }
        }
        if (name != currentName && ProjectStore.exists(this, name)) {
            confirm("Ya existe un proyecto con ese nombre. ¿Reemplazarlo?", "Reemplazar") { commit() }
        } else {
            commit()
        }
    }

    private fun doSave(after: (() -> Unit)? = null) {
        val n = currentName
        if (n == null) askName("") { saveWithName(it, after) }
        else saveWithName(n, after)
    }

    private fun guardUnsaved(what: String, then: () -> Unit) {
        if (currentSig() == savedSig) {
            then()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Cambios sin guardar")
            .setMessage("Tienes cambios sin guardar en este proyecto.")
            .setPositiveButton("Guardar y $what") { _, _ -> doSave { then() } }
            .setNegativeButton("Descartar y $what") { _, _ -> then() }
            .setNeutralButton("Cancelar", null)
            .show()
    }

    private fun newProject() {
        guardUnsaved("crear nuevo") {
            composer.newProject()
            applySettings(120, 2, true, false)
            currentName = null
            ProjectStore.delete(this, ProjectStore.AUTOSAVE)
            savedSig = currentSig()
            refreshTitle()
        }
    }

    private fun loadProject(name: String) {
        val d = ProjectStore.load(this, name)
        if (d == null) {
            toast("No se pudo abrir el proyecto")
            return
        }
        applyData(d)
        currentName = name
        savedSig = currentSig()
        refreshTitle()
    }

    private fun pickProject(title: String, onPick: (String) -> Unit) {
        val list = ProjectStore.list(this)
        if (list.isEmpty()) {
            toast("No hay proyectos guardados")
            return
        }
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val labels = list.map { it.name + "\n" + df.format(Date(it.modified)) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, i -> onPick(list[i].name) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun openProject() {
        guardUnsaved("abrir otro") {
            pickProject("Abrir proyecto") { loadProject(it) }
        }
    }

    private fun deleteProject() {
        pickProject("Borrar proyecto") { name ->
            confirm("¿Borrar \"$name\"? No se puede recuperar.", "Borrar") {
                ProjectStore.delete(this, name)
                if (name == currentName) {
                    currentName = null
                    savedSig = currentSig() + 1   // el contenido queda sin guardar
                }
                refreshTitle()
                toast("Proyecto borrado")
            }
        }
    }

    private fun showProjectMenu() {
        val items = arrayOf("Nuevo", "Guardar", "Guardar como…", "Abrir", "Borrar", "Importar MIDI")
        AlertDialog.Builder(this)
            .setTitle("Proyecto: " + (currentName ?: "Sin título"))
            .setItems(items) { _, i ->
                when (i) {
                    0 -> newProject()
                    1 -> doSave()
                    2 -> askName(currentName ?: "") { saveWithName(it, null) }
                    3 -> openProject()
                    4 -> deleteProject()
                    5 -> importMidi()
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ---------- Armonización de melodías ----------
    private fun showHarmonizeDialog(
        melody: List<NoteEvent>,
        initialChoice: Int = 0,
        detect: Boolean = true
    ) {
        if (melody.isEmpty()) {
            toast("Selecciona al menos una nota")
            return
        }
        val choices = HarmonyInterval.values()
        val labels = choices.map { it.label }.toTypedArray()
        var selected = initialChoice.coerceIn(0, choices.size - 1)
        // La tonalidad se deduce de la progresión y la melodía (no del último acorde
        // arrastrado en el círculo); siempre se puede cambiar con "Cambiar tonalidad".
        if (detect) composer.setKey(MelodyHarmonizer.detectKey(composer.notesSnapshot(), composer.getKey()))
        val key = composer.getKey()
        // Sin setMessage: en Android el mensaje oculta la lista de opciones.
        // La tonalidad va en el título para que siempre se vea en qué escala se armoniza.
        AlertDialog.Builder(this)
            .setTitle("Armonizar en la escala de ${composer.keyName(key)} mayor")
            .setSingleChoiceItems(labels, selected) { _, which -> selected = which }
            .setPositiveButton("Añadir voz") { _, _ ->
                val results = MelodyHarmonizer.analyze(
                    melody, key, choices[selected], composer.notesSnapshot()
                )
                val added = composer.addNotes(results.map { it.note })
                if (added > 0) {
                    refreshTitle()
                    showHarmonyReport(results, key, choices[selected])
                } else {
                    toast("Ninguna nota cumplió las reglas de armonización")
                }
            }
            .setNeutralButton("Cambiar tonalidad") { _, _ ->
                showHarmonyKeyPicker(melody, selected)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Muestra, nota por nota, qué criterio teórico produjo cada nota de la segunda voz. */
    private fun showHarmonyReport(
        results: List<MelodyHarmonizer.HarmonyResult>,
        key: Int,
        mode: HarmonyInterval
    ) {
        val names = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
        fun noteName(p: Int) = names[Math.floorMod(p, 12)] + (Math.floorDiv(p, 12) - 1)
        val lines = results.joinToString("\n") { r ->
            val from = noteName(r.sourcePitch)
            "$from (${r.role.label}, ${r.chord}) → ${noteName(r.note.pitch)}: ${r.rule}"
        }
        AlertDialog.Builder(this)
            .setTitle("${mode.label} en ${composer.keyName(key)} mayor")
            .setMessage(lines)
            .setPositiveButton("OK", null)
            .show()
    }

    /** Permite fijar la tonalidad de la canción antes de armonizar. */
    private fun showHarmonyKeyPicker(melody: List<NoteEvent>, choice: Int) {
        val keys = Array(12) { composer.keyName(it) + " mayor" }
        AlertDialog.Builder(this)
            .setTitle("Tonalidad de la canción")
            .setSingleChoiceItems(keys, composer.getKey()) { dialog, which ->
                composer.setKey(which)
                dialog.dismiss()
                showHarmonizeDialog(melody, choice, detect = false)
            }
            .setNegativeButton("Volver") { _, _ -> showHarmonizeDialog(melody, choice, detect = false) }
            .show()
    }

    // ---------- Importar MIDI ----------
    private fun importMidi() {
        if (composer.notesCount() == 0) {
            pickMidi(true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Importar MIDI")
            .setMessage("¿Qué hago con las notas que ya tienes?")
            .setPositiveButton("Reemplazar") { _, _ ->
                guardUnsaved("reemplazar") { pickMidi(true) }
            }
            .setNegativeButton("Agregar") { _, _ -> pickMidi(false) }
            .setNeutralButton("Cancelar", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun pickMidi(replace: Boolean) {
        pendingReplace = replace
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("audio/midi", "audio/mid", "audio/x-midi", "application/x-midi", "application/octet-stream")
            )
        }
        try {
            startActivityForResult(intent, REQ_MIDI)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_MIDI || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
        if (bytes == null || bytes.size > 5_000_000) {
            toast("No se pudo leer el archivo")
            return
        }
        val imp = MidiImporter.parse(bytes)
        if (imp == null) {
            toast("El archivo no es un MIDI válido")
            return
        }
        composer.stop()
        composer.loadNotes(imp.notes, pendingReplace)
        if (pendingReplace && imp.bpm != null) applySettings(imp.bpm, gridIdx, snapOn, loopOn)
        refreshTitle()

        val extra = ArrayList<String>()
        if (imp.outOfRange > 0) extra.add("${imp.outOfRange} fuera del rango de notas")
        if (imp.outOfTime > 0) extra.add("${imp.outOfTime} pasan del compás 16")
        if (imp.tooMany > 0) extra.add("${imp.tooMany} omitidas por exceso de notas (máximo 800)")
        if (imp.drums > 0) extra.add("percusión omitida")
        if (extra.isEmpty()) {
            toast("Importadas ${imp.notes.size} notas")
        } else {
            AlertDialog.Builder(this)
                .setTitle("MIDI importado")
                .setMessage("Se importaron ${imp.notes.size} notas.\n\nNo cupieron o se omitieron: " + extra.joinToString(", ") + ".")
                .setPositiveButton("Aceptar", null)
                .show()
        }
    }

    // ---------- Autoguardado ----------
    private fun autosave() {
        val prefs = getSharedPreferences("harmony", MODE_PRIVATE)
        val name = currentName
        if (name != null) {
            if (currentSig() != savedSig) {
                if (ProjectStore.save(this, name, captureData())) savedSig = currentSig()
            }
            prefs.edit().putString("last", name).apply()
        } else {
            if (composer.notesCount() == 0) ProjectStore.delete(this, ProjectStore.AUTOSAVE)
            else ProjectStore.save(this, ProjectStore.AUTOSAVE, captureData())
            prefs.edit().putString("last", "").apply()
        }
    }

    private fun restoreLast() {
        val last = getSharedPreferences("harmony", MODE_PRIVATE).getString("last", null) ?: return
        if (last.isNotEmpty() && ProjectStore.exists(this, last)) {
            loadProject(last)
            return
        }
        if (ProjectStore.exists(this, ProjectStore.AUTOSAVE)) {
            val d = ProjectStore.load(this, ProjectStore.AUTOSAVE)
            if (d != null) {
                applyData(d)
                currentName = null
                savedSig = currentSig() + 1   // proyecto sin nombre: sigue sin guardar
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        page.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(
                insets.systemWindowInsetLeft + dp(10),
                insets.systemWindowInsetTop + dp(8),
                insets.systemWindowInsetRight + dp(10),
                insets.systemWindowInsetBottom + dp(8)
            )
            insets
        }

        composer = ComposerView(this)
        composer.bpm = bpm
        composer.gridStep = gridSteps[gridIdx]

        // Encabezado: título, nombre del proyecto y modo
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "MIDI Piano Action"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            letterSpacing = 0.02f
        }
        projectLabel = TextView(this).apply {
            text = "Sin título"
            textSize = 11f
            setTextColor(Color.rgb(140, 150, 172))
            maxLines = 1
        }
        titleBox.addView(title)
        titleBox.addView(projectLabel)
        modeButton = styledButton("Modo detallado", panel) {
            expanded = !expanded
            modeButton.text = if (expanded) "Modo composición" else "Modo detallado"
            composer.setExpanded(expanded)
        }
        modeButton.textSize = 12f
        modeButton.setPadding(dp(12), 0, dp(12), 0)
        header.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(modeButton, LinearLayout.LayoutParams(-2, dp(36)))
        page.addView(header)

        // Barra de transporte: ⏮, Play, BPM
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val rewindButton = styledButton("⏮", panel) { composer.rewind() }
        rewindButton.textSize = 17f
        playButton = styledButton("▶ Play", accent) {
            if (composer.isPlaying) composer.stop() else composer.play()
        }
        composer.onPlayState = { playing ->
            playButton.text = if (playing) "■ Stop" else "▶ Play"
            paintButton(playButton, if (playing) danger else accent)
        }
        bpmText = TextView(this).apply {
            text = "$bpm BPM"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        gridButton = styledButton("Rejilla " + gridLabels[gridIdx], panel) {
            gridIdx = (gridIdx + 1) % gridLabels.size
            gridButton.text = "Rejilla " + gridLabels[gridIdx]
            composer.gridStep = gridSteps[gridIdx]
            refreshTitle()
        }
        gridButton.textSize = 11f
        snapButton = styledButton("Imán: SÍ", accent) {
            snapOn = !snapOn
            composer.snapOn = snapOn
            updateSnapLoopButtons()
            refreshTitle()
        }
        snapButton.textSize = 11f
        loopButton = styledButton("Loop: NO", panel) {
            loopOn = !loopOn
            composer.loop = loopOn
            updateSnapLoopButtons()
            refreshTitle()
        }
        loopButton.textSize = 11f
        followButton = styledButton("Seguir: NO", panel) {
            followOn = !followOn
            followButton.text = if (followOn) "Seguir: SÍ" else "Seguir: NO"
            paintButton(followButton, if (followOn) accent else panel)
            composer.follow = followOn
        }
        followButton.textSize = 11f
        // Si el usuario toca el piano roll mientras suena, el seguimiento se apaga solo
        composer.onFollowChanged = { on ->
            followOn = on
            followButton.text = if (on) "Seguir: SÍ" else "Seguir: NO"
            paintButton(followButton, if (on) accent else panel)
        }
        composer.onEdited = { refreshTitle() }

        transport.addView(rewindButton, weight(0.7f))
        transport.addView(playButton, weight(1.5f))
        transport.addView(repeatButton("−", -1), weight(0.7f))
        transport.addView(bpmText, weight(1.2f))
        transport.addView(repeatButton("+", 1), weight(0.7f))
        val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(6) }
        page.addView(transport, lp)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(gridButton, weight(1f))
        row2.addView(snapButton, weight(1f))
        row2.addView(loopButton, weight(1f))
        row2.addView(followButton, weight(1f))
        page.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        page.addView(composer, LinearLayout.LayoutParams(-1, 0, 1f))

        // Acciones inferiores
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val undo = styledButton("Deshacer", panel) { composer.undo() }
        val project = styledButton("Proyecto", panel) { showProjectMenu() }
        val export = styledButton("Exportar MIDI", accent) {
            MidiExporter.share(this@MainActivity, composer.notesSnapshot())
        }
        harmonizeButton = styledButton("Armonizar", panel) {
            if (!composer.isSelectingNotes()) {
                if (composer.notesCount() == 0) {
                    toast("Primero crea o importa notas en el piano roll")
                } else {
                    composer.beginNoteSelection()
                    harmonizeButton.text = "Confirmar (0)"
                    toast("Toca las notas que quieres armonizar; puedes marcar varias.")
                }
            } else {
                val selected = composer.selectedNotesSnapshot()
                composer.endNoteSelection()
                harmonizeButton.text = "Armonizar"
                if (selected.isEmpty()) {
                    toast("Selección cancelada")
                } else {
                    showHarmonizeDialog(selected)
                }
            }
        }
        composer.onSelectionChanged = { count ->
            if (composer.isSelectingNotes()) harmonizeButton.text = "Confirmar ($count)"
        }
        val ap = { left: Int, right: Int ->
            LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                topMargin = dp(8); leftMargin = dp(left); rightMargin = dp(right)
            }
        }
        actions.addView(undo, ap(0, 4))
        actions.addView(project, ap(4, 4))
        actions.addView(export, ap(4, 3))
        actions.addView(harmonizeButton, ap(3, 0))
        page.addView(actions)

        setContentView(page)
        page.requestApplyInsets()

        // Continuar con el último proyecto
        restoreLast()
        if (currentName == null && composer.notesCount() == 0) savedSig = currentSig()
        refreshTitle()
    }

    override fun onPause() {
        composer.stop()
        autosave()
        super.onPause()
    }
}
