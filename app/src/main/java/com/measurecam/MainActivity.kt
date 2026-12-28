package com.measurecam

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.measurecam.capture.CameraEnvironmentTracker
import com.measurecam.capture.CaptureFormDialog
import com.measurecam.capture.CapturePhotoProcessor
import com.measurecam.capture.ChainagePlanner
import com.measurecam.capture.WatermarkPreviewDragController
import com.measurecam.data.AppPreferences
import com.measurecam.data.CaptureTemplate
import com.measurecam.data.MeasureCategory
import com.measurecam.data.PhotoNamingMode
import com.measurecam.data.StickyField
import com.measurecam.data.TemplateRepository
import com.measurecam.databinding.ActivityMainBinding
import com.measurecam.render.CaptureMetaFactory
import com.measurecam.render.WatermarkRenderer
import com.measurecam.storage.GalleryNavigation
import com.measurecam.ui.applyEdgeInsets
import com.measurecam.ui.createSelectableChip
import com.measurecam.ui.dp
import com.measurecam.ui.showToast
import com.measurecam.util.CaptureOrientation
import com.measurecam.util.ImageLoader
import com.measurecam.util.LocationHelper
import com.measurecam.widget.StyleDialogs
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private val ioExecutor = Executors.newSingleThreadExecutor()

    // WorkflowInstrumentation 通过反射检查此字段，保持名称与位置不变。
    private var imageCapture: ImageCapture? = null
    private var previewUseCase: Preview? = null
    private var camera: Camera? = null
    private var startingCamera = false
    private var captureRotation = Surface.ROTATION_0

    private val orientationListener by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                updateCaptureOrientation(orientation)
            }
        }
    }

    internal fun updateCaptureOrientation(degrees: Int) {
        captureRotation = CaptureOrientation.rotationFor(degrees, captureRotation)
        if (!busy) imageCapture?.targetRotation = captureRotation
    }

    private lateinit var envTracker: CameraEnvironmentTracker
    private lateinit var previewDrag: WatermarkPreviewDragController

    private var template: CaptureTemplate? = null
    private var category: MeasureCategory? = null
    private var pendingDecode: Future<Bitmap?>? = null
    private var pendingMove: Double? = null
    private var busy = false

    private var zoomMin = 1f
    private var zoomMax = 1f
    private var zoomRatio = 1f

    private var capturedAt: Long = 0L
    private var capturedLat: Double? = null
    private var capturedLon: Double? = null
    private var capturedAddress: String? = null
    private var capturedWeather: String? = null

    private val galleryPicker =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            GalleryNavigation.onSelection(this, result)
        }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        if (hasCameraPermission()) {
            hideCameraStatus()
            startCamera()
            if (LocationHelper.hasPermission(this)) envTracker.startLocationTracking()
        } else {
            showCameraStatus(
                messageRes = R.string.camera_status_permission,
                actionRes = R.string.action_go_settings,
                action = { openAppSettings() }
            )
            showCameraPermissionDialog()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.topBar.applyEdgeInsets(applyTop = true)
        binding.bottomBar.applyEdgeInsets(applyBottom = true)

        template = TemplateRepository.selectedTemplate(this)
        zoomRatio = AppPreferences.zoomRatio(this)

        envTracker = CameraEnvironmentTracker(
            context = this,
            isWeatherEnabled = { template?.showWeather == true },
            isActive = { !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
            onUpdated = { refreshWatermarkPreview() }
        )

        previewDrag = WatermarkPreviewDragController(
            root = binding.root,
            topBar = binding.topBar,
            bottomBar = binding.bottomBar,
            previewView = binding.watermarkPreview,
            templateProvider = { template },
            isBusy = { busy },
            onPositionCommitted = { point ->
                val current = template ?: return@WatermarkPreviewDragController
                val updated = current.copy(watermarkPosition = point)
                val list = TemplateRepository.load(this)
                    .map { if (it.id == current.id) updated else it }
                    .toMutableList()
                if (TemplateRepository.save(this, list)) {
                    template = updated
                } else {
                    showToast(R.string.record_write_failed)
                }
            }
        )

        updatePreviewMaxWidth()
        bindUi()
        setupZoomGesture()
        previewDrag.attach()
        ensurePermissions()
    }

    override fun onResume() {
        super.onResume()
        if (orientationListener.canDetectOrientation()) orientationListener.enable()
        envTracker.resumeWeather()

        if (imageCapture == null && hasCameraPermission()) {
            hideCameraStatus()
            startCamera()
            if (LocationHelper.hasPermission(this)) envTracker.startLocationTracking()
        }
        if (!busy) {
            template = TemplateRepository.selectedTemplate(this)
            category = template?.category(category?.id)
            renderTemplateChips()
            renderStickyChips()
            renderCategoryChips()
            refreshWatermarkPreview()
        }
    }

    override fun onPause() {
        envTracker.pauseWeather()
        orientationListener.disable()
        super.onPause()
        AppPreferences.setZoomRatio(this, zoomRatio)
    }

    override fun onDestroy() {
        super.onDestroy()
        orientationListener.disable()
        envTracker.release()
        cameraExecutor.shutdown()
        ioExecutor.shutdown()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        previewUseCase?.targetRotation = currentDisplayRotation()
        updatePreviewMaxWidth()
        template?.let { previewDrag.applyAnchor(it.anchor()) }
    }

    private fun updatePreviewMaxWidth() {
        val screenW = resources.displayMetrics.widthPixels
        binding.watermarkPreview.maxWidth = minOf((screenW * 0.72f).toInt(), dp(300))
    }

    private fun currentDisplayRotation(): Int =
        binding.previewView.display?.rotation ?: Surface.ROTATION_0

    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    // ---------------- 权限与相机 ----------------

    private fun ensurePermissions() {
        val needed = mutableListOf<String>()
        if (!hasCameraPermission()) needed.add(Manifest.permission.CAMERA)
        if (!LocationHelper.hasPermission(this)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        if (needed.isEmpty()) {
            startCamera()
            envTracker.startLocationTracking()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun showCameraPermissionDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.perm_camera_title)
            .setMessage(R.string.perm_camera_msg)
            .setCancelable(false)
            .setPositiveButton(R.string.action_go_settings) { _, _ -> openAppSettings() }
            .setNegativeButton(R.string.action_exit) { _, _ -> finish() }
            .show()
    }

    private fun showCameraStatus(messageRes: Int, actionRes: Int, action: () -> Unit) {
        binding.tvCameraStatus.setText(messageRes)
        binding.btnCameraAction.setText(actionRes)
        binding.btnCameraAction.setOnClickListener { action() }
        binding.cameraStatusPanel.visibility = View.VISIBLE
    }

    private fun hideCameraStatus() {
        binding.cameraStatusPanel.visibility = View.GONE
    }

    private fun openAppSettings() {
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }.onFailure { showToast(R.string.perm_camera_msg) }
    }

    private fun startCamera() {
        if (startingCamera || isFinishing || isDestroyed) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) return
        startingCamera = true

        val providerFuture = try {
            ProcessCameraProvider.getInstance(this)
        } catch (e: Exception) {
            startingCamera = false
            onCameraStartFailed(e)
            return
        }

        try {
            providerFuture.addListener({
                startingCamera = false
                if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                    return@addListener
                }
                val provider = try {
                    providerFuture.get()
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    onCameraStartFailed(e)
                    return@addListener
                } catch (e: ExecutionException) {
                    onCameraStartFailed(e.cause ?: e)
                    return@addListener
                } catch (e: Exception) {
                    onCameraStartFailed(e)
                    return@addListener
                }

                try {
                    val preview = Preview.Builder()
                        .setTargetRotation(currentDisplayRotation())
                        .build()
                        .also { it.setSurfaceProvider(binding.previewView.surfaceProvider) }

                    val capture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setTargetRotation(captureRotation)
                        .build()

                    provider.unbindAll()
                    val cam = provider.bindToLifecycle(
                        this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture
                    )
                    camera = cam
                    imageCapture = capture
                    previewUseCase = preview
                    hideCameraStatus()

                    cam.cameraInfo.zoomState.value?.let { zs ->
                        cam.cameraControl.setZoomRatio(
                            zoomRatio.coerceIn(zs.minZoomRatio, zs.maxZoomRatio)
                        )
                    }
                    cam.cameraInfo.zoomState.removeObservers(this)
                    cam.cameraInfo.zoomState.observe(this) { zs ->
                        zoomMin = zs.minZoomRatio
                        zoomMax = zs.maxZoomRatio
                        zoomRatio = zs.zoomRatio
                        binding.zoomDial.setRange(zoomMin, zoomMax, zoomRatio)
                    }
                } catch (e: Exception) {
                    onCameraStartFailed(e)
                }
            }, ContextCompat.getMainExecutor(this))
        } catch (e: Exception) {
            startingCamera = false
            onCameraStartFailed(e)
        }
    }

    private fun onCameraStartFailed(cause: Throwable? = null) {
        Log.e(TAG, "Camera initialization failed", cause)
        camera = null
        imageCapture = null
        previewUseCase = null
        if (isFinishing || isDestroyed) return
        showToast(R.string.camera_start_failed)
        showCameraStatus(
            messageRes = R.string.camera_status_error,
            actionRes = R.string.retry,
            action = {
                hideCameraStatus()
                startCamera()
            }
        )
    }

    // ---------------- 变焦 ----------------

    private fun setupZoomGesture() {
        val detector = ScaleGestureDetector(
            this,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    if (zoomMax <= zoomMin) return false
                    val target = (zoomRatio * detector.scaleFactor).coerceIn(zoomMin, zoomMax)
                    camera?.cameraControl?.setZoomRatio(target)
                    binding.zoomDial.setRatio(target)
                    return true
                }
            }
        )

        binding.previewView.setOnTouchListener { view, event ->
            detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
            true
        }
        binding.zoomDial.onRatioChanged = { ratio ->
            camera?.cameraControl?.setZoomRatio(ratio)
        }
        binding.zoomDial.onRatioSettled = { ratio ->
            zoomRatio = ratio
            camera?.cameraControl?.setZoomRatio(ratio)
        }
    }

    // ---------------- 界面 ----------------

    private fun bindUi() {
        binding.zoomDial.setRange(1f, 8f, zoomRatio)
        binding.btnShutter.setOnClickListener { takePicture() }
        binding.btnSettings.setOnClickListener {
            val current = template ?: return@setOnClickListener
            StyleDialogs.watermark(
                this, current.watermarkStyle, current.scale(), current.showWeather
            ) { style, scale, weather ->
                val changed = current.copy(
                    watermarkStyle = style,
                    watermarkScale = scale,
                    showWeather = weather
                )
                val list = TemplateRepository.load(this)
                    .map { if (it.id == current.id) changed else it }
                    .toMutableList()
                if (TemplateRepository.save(this, list)) {
                    template = changed
                    refreshWatermarkPreview()
                    envTracker.requestWeather()
                    showToast(getString(R.string.settings_saved_toast, current.name))
                } else {
                    showToast(R.string.record_write_failed)
                }
            }
        }
        binding.btnTemplates.setOnClickListener {
            startActivity(Intent(this, TemplateListActivity::class.java))
        }
        binding.btnRecords.setOnClickListener {
            startActivity(Intent(this, RecordListActivity::class.java))
        }
        binding.btnGallery.setOnClickListener {
            GalleryNavigation.open(this) { galleryPicker.launch(it) }
        }
    }

    private fun renderTemplateChips() {
        val row = binding.templateRow
        row.removeAllViews()
        val currentId = template?.id
        TemplateRepository.load(this).forEach { item ->
            val chip = createSelectableChip(item.name, item.id == currentId)
            chip.setOnClickListener {
                TemplateRepository.select(this, item.id)
                template = item
                category = null
                renderTemplateChips()
                renderStickyChips()
                renderCategoryChips()
                refreshWatermarkPreview()
            }
            row.addView(chip)
        }
    }

    private fun renderStickyChips() {
        val current = template ?: return
        val row = binding.stickyRow
        row.removeAllViews()
        current.activeSticky().forEach { field ->
            val value = AppPreferences.stickyValue(this, current.id, field)
            val label = if (value.isBlank()) "${field.label} ＋" else "${field.label}: $value"
            val chip = createSelectableChip(label, false)
            chip.setOnClickListener { editSticky(field) }
            row.addView(chip)
        }
    }

    private fun renderCategoryChips() {
        val current = template ?: return
        val row = binding.categoryRow
        row.removeAllViews()

        val categories = current.activeCategories()
        if (categories.isEmpty()) {
            category = null
            return
        }
        val remembered = TemplateRepository.selectedCategory(this, current.id)
        if (category == null || categories.none { it.id == category?.id }) {
            category = categories.firstOrNull { it.id == remembered } ?: categories.first()
        }

        categories.forEach { cat ->
            val chip = createSelectableChip(cat.name, cat.id == category?.id)
            chip.setOnClickListener {
                category = cat
                TemplateRepository.selectCategory(this, current.id, cat.id)
                renderCategoryChips()
                refreshWatermarkPreview()
            }
            row.addView(chip)
        }

        val index = categories.indexOfFirst { it.id == category?.id }
        val activeChip = if (index >= 0) row.getChildAt(index) else null
        activeChip?.post {
            binding.scrollCategory.smoothScrollTo(
                (activeChip.left - dp(12)).coerceAtLeast(0), 0
            )
        }
    }

    private fun editSticky(field: StickyField) {
        val current = template ?: return
        val input = EditText(this).apply {
            setText(AppPreferences.stickyValue(this@MainActivity, current.id, field))
            isSingleLine = true
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = ContextCompat.getDrawable(context, R.drawable.bg_value_box)
        }
        val container = android.widget.FrameLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(field.label)
            .setView(container)
            .setPositiveButton(R.string.ok) { _, _ ->
                AppPreferences.setStickyValue(
                    this, current.id, field.id, input.text.toString().trim()
                )
                renderStickyChips()
                refreshWatermarkPreview()
            }
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
            input.requestFocus()
            input.setSelection(0, input.text.length)
            input.postDelayed({
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }, 120)
        }
        dialog.show()
    }

    private fun refreshWatermarkPreview() {
        val current = template ?: return
        val meta = CaptureMetaFactory.fromTemplate(
            template = current,
            category = category,
            stickyValues = AppPreferences.stickyValuesFor(this, current),
            measureValues = emptyMap(),
            timeMillis = System.currentTimeMillis(),
            lat = envTracker.lat,
            lon = envTracker.lon,
            address = envTracker.address,
            weather = envTracker.currentWeatherDisplay(current.showWeather)
        )
        binding.watermarkPreview.text = WatermarkRenderer.previewText(meta)
        binding.watermarkPreview.textSize = 11f * current.scale()
        binding.watermarkPreview.background = GradientDrawable().apply {
            setColor(WatermarkRenderer.parseColor(meta.style.background, Color.BLACK))
            alpha = meta.style.alpha()
            cornerRadius = dp(8).toFloat()
        }
        previewDrag.applyAnchor(current.anchor())
    }

    // ---------------- 拍摄主流程 ----------------

    private fun takePicture() {
        if (busy) return
        val capture = imageCapture ?: return
        val currentTemplate = template ?: return
        val currentCategory = category ?: currentTemplate.activeCategories().firstOrNull()

        if (currentCategory == null || currentCategory.activeFields().isEmpty()) {
            showToast(R.string.no_field)
            return
        }

        capture.targetRotation = captureRotation
        busy = true
        setControlsEnabled(false)

        capturedAt = System.currentTimeMillis()
        capturedLat = envTracker.lat
        capturedLon = envTracker.lon
        capturedAddress = envTracker.address
        capturedWeather = envTracker.snapshotWeather(currentTemplate.showWeather)

        val file = File(cacheDir, "cap_$capturedAt.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        capture.takePicture(options, cameraExecutor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) {
                        file.delete()
                        return@runOnUiThread
                    }
                    pendingDecode = ioExecutor.submit(Callable<Bitmap?> { ImageLoader.load(file) })
                    showCaptureForm(file, currentCategory)
                }
            }

            override fun onError(exception: ImageCaptureException) {
                runOnUiThread {
                    busy = false
                    setControlsEnabled(true)
                    showToast(getString(R.string.capture_failed, exception.message.orEmpty()))
                }
            }
        })
    }

    private fun formatChainageNote(plan: ChainagePlanner.Plan): String {
        val base = when (plan.noteKind) {
            ChainagePlanner.NoteKind.NONE -> ""
            ChainagePlanner.NoteKind.FIRST_ENTRY -> getString(R.string.chainage_first)
            ChainagePlanner.NoteKind.SAME_POINT -> getString(R.string.chainage_note_same, plan.deltaMeters)
            ChainagePlanner.NoteKind.GPS_ADVANCE -> getString(R.string.chainage_note_gps, plan.deltaMeters)
            ChainagePlanner.NoteKind.STEP_ADVANCE -> getString(R.string.chainage_note_step, plan.deltaMeters)
        }
        val capped = plan.cappedLimit
        return if (capped != null) getString(R.string.chainage_note_capped, base, capped) else base
    }

    private fun showCaptureForm(file: File, initialCategory: MeasureCategory) {
        val currentTemplate = template ?: return
        val state = TemplateRepository.chainageState(this, currentTemplate.id)
        val plan = ChainagePlanner.plan(currentTemplate, state, capturedLat, capturedLon)
        pendingMove = plan.moveMeters

        CaptureFormDialog(
            context = this,
            template = currentTemplate,
            initialCategoryId = initialCategory.id,
            lastValues = TemplateRepository.lastMeasureValues(this, currentTemplate.id),
            chainagePrefill = plan.prefill,
            chainageNote = formatChainageNote(plan),
            lastChainage = if (currentTemplate.autoChainage) state?.meters else null,
            onConfirmed = { categoryId, values ->
                val chosen = currentTemplate.category(categoryId) ?: initialCategory
                category = chosen
                TemplateRepository.selectCategory(this, currentTemplate.id, chosen.id)
                renderCategoryChips()
                saveCapturedPhoto(file, currentTemplate, chosen, values)
            },
            onCancelled = {
                val abandoned = pendingDecode
                pendingDecode = null
                ioExecutor.execute {
                    runCatching { abandoned?.get()?.recycle() }
                    file.delete()
                }
                busy = false
                setControlsEnabled(true)
                showToast(R.string.capture_discarded)
            },
            stickyValues = AppPreferences.stickyValuesFor(this, currentTemplate),
            capturedAt = capturedAt
        ).showForm()
    }

    private fun saveCapturedPhoto(
        source: File,
        currentTemplate: CaptureTemplate,
        chosenCategory: MeasureCategory,
        values: Map<String, String>
    ) {
        val request = CapturePhotoProcessor.Request(
            sourceFile = source,
            template = currentTemplate,
            category = chosenCategory,
            stickyValues = AppPreferences.stickyValuesFor(this, currentTemplate),
            measureValues = values,
            capturedAt = capturedAt,
            lat = capturedLat,
            lon = capturedLon,
            address = capturedAddress,
            weather = capturedWeather,
            moveMeters = pendingMove,
            pendingDecode = pendingDecode
        )
        pendingDecode = null
        binding.savingPanel.visibility = View.VISIBLE

        ioExecutor.execute {
            val result = CapturePhotoProcessor.process(this, request)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                binding.savingPanel.visibility = View.GONE
                busy = false
                setControlsEnabled(true)
                when (result.status) {
                    CapturePhotoProcessor.Status.DECODE_FAILED -> showToast(R.string.capture_read_failed)
                    CapturePhotoProcessor.Status.SAVE_FAILED -> showToast(R.string.capture_save_failed)
                    CapturePhotoProcessor.Status.RECORD_FAILED -> showToast(R.string.capture_record_write_failed)
                    CapturePhotoProcessor.Status.SUCCESS -> {
                        val customNaming = currentTemplate.namingRule().resolvedMode() != PhotoNamingMode.DEFAULT
                        val savedTarget = if (!result.photoFolder.isNullOrBlank()) {
                            "${result.photoFolder}/${result.photoName}"
                        } else {
                            result.photoName
                        }
                        when {
                            result.chainageText.isNotBlank() && (customNaming || !result.photoFolder.isNullOrBlank()) ->
                                showToast(getString(R.string.saved_chainage_detail_toast, result.chainageText, savedTarget))
                            result.chainageText.isNotBlank() ->
                                showToast(getString(R.string.saved_chainage_toast, result.chainageText))
                            customNaming || !result.photoFolder.isNullOrBlank() ->
                                showToast(getString(R.string.saved_detail_toast, savedTarget))
                            else -> showToast(R.string.saved_toast)
                        }
                    }
                }
            }
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        binding.btnShutter.isEnabled = enabled
        binding.btnShutter.alpha = if (enabled) 1f else 0.45f
        binding.btnSettings.isEnabled = enabled
        binding.btnTemplates.isEnabled = enabled
        binding.btnRecords.isEnabled = enabled
        binding.btnGallery.isEnabled = enabled
        listOf(binding.templateRow, binding.stickyRow, binding.categoryRow).forEach { row ->
            for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = enabled
        }
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}
