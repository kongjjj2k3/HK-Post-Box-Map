package com.kongjjj.hkpostboxchecker

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.slider.Slider
import com.google.android.material.snackbar.Snackbar
import com.kongjjj.hkpostboxchecker.adapter.PostBoxAdapter
import com.kongjjj.hkpostboxchecker.databinding.ActivityMainBinding
import com.kongjjj.hkpostboxchecker.model.PostBox
import com.kongjjj.hkpostboxchecker.model.TrackRecord
import com.kongjjj.hkpostboxchecker.repository.TrackRepository
import com.kongjjj.hkpostboxchecker.service.GpsTrackingService
import com.kongjjj.hkpostboxchecker.service.TrackingState
import com.kongjjj.hkpostboxchecker.ui.PostBoxDetailBottomSheet
import com.kongjjj.hkpostboxchecker.ui.SequenceListBottomSheet
import com.kongjjj.hkpostboxchecker.ui.SettingsBottomSheet
import com.kongjjj.hkpostboxchecker.ui.TrackHistoryBottomSheet
import com.kongjjj.hkpostboxchecker.viewmodel.MainViewModel
import com.kongjjj.hkpostboxchecker.viewmodel.UiState
import com.kongjjj.hkpostboxchecker.viewmodel.ViewMode
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MainViewModel by viewModels()
    private lateinit var trackRepository: TrackRepository

    private lateinit var mapView: MapView
    private var myLocationOverlay: MyLocationNewOverlay? = null
    private lateinit var postBoxAdapter: PostBoxAdapter
    private var optionsMenu: Menu? = null

    // Foreground GPS Service variables
    private var trackingService: GpsTrackingService? = null
    private var isServiceBound = false

    private var useRedTrackingLine = false
    private var activePolyline: Polyline? = null
    private var displayedHistoryPolyline: Polyline? = null
    private val historyMarkers = mutableListOf<Marker>()

    // Planned Route Overlay
    private var plannedRoutePolyline: Polyline? = null
    private val plannedRouteMarkers = mutableListOf<Marker>()

    // Tile Source Selection
    private var selectedTileSourceIndex = 0
    private val tileSourceMapTilerOmt = XYTileSource(
        "MapTiler_OMT",
        0,
        19,
        256,
        ".png",
        arrayOf(
            "https://a.tile.openstreetmap.fr/hot/",
            "https://b.tile.openstreetmap.fr/hot/",
        )
    )

    // Hong Kong Center Coordinates
    private val hkCenterPoint = GeoPoint(22.3193, 114.1694)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as GpsTrackingService.LocalBinder
            trackingService = binder.getService()
            isServiceBound = true
            observeTrackingService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            trackingService = null
            isServiceBound = false
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false

        if (fineGranted || coarseGranted) {
            enableMyLocation()
        } else {
            Toast.makeText(this, if (viewModel.uiState.value.isTraditionalChinese) "需要定位權限以顯示位置及記錄軌跡" else "Location permission required", Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // osmdroid configuration using non-deprecated shared preferences
        Configuration.getInstance().userAgentValue = packageName
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid_prefs", MODE_PRIVATE))

        trackRepository = TrackRepository(applicationContext)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, 0, systemBars.right, systemBars.bottom)
            insets
        }

        setSupportActionBar(binding.toolbar)

        setupMapView()
        setupRecyclerView()
        setupSearchView()
        setupDistrictChips(isTc = true)
        setupFabButtons()
        observeViewModel()
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, GpsTrackingService::class.java)
        bindService(intent, serviceConnection, BIND_AUTO_CREATE)
    }

    override fun onStop() {
        super.onStop()
        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
    }

    private fun setupMapView() {
        mapView = binding.contentMain.mapView
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)
        mapView.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)

        // Set tile DPI scaling & scale factor to 1.00f
        mapView.isTilesScaledToDpi = true
        mapView.tilesScaleFactor = 1.00f

        // Set Max Native Zoom Level to 19.0 to prevent pixelation/blurriness
        mapView.minZoomLevel = 10.0
        mapView.maxZoomLevel = 19.0
        mapView.controller.setZoom(13.0)
        mapView.controller.setCenter(hkCenterPoint)

        mapView.addMapListener(
            object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean {
                    return false
                }

                override fun onZoom(event: ZoomEvent?): Boolean {
                    runOnUiThread {
                        updateZoomLevelDisplay()
                    }
                    return false
                }
            }
        )

        // Map events overlay for long press to add new postbox
        val mapEventsReceiver = object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                return false
            }

            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (viewModel.uiState.value.isEditModeEnabled && (p != null)) {
                    showAddPostBoxDialog(p.latitude, p.longitude)
                    return true
                }
                return false
            }
        }
        val eventsOverlay = MapEventsOverlay(mapEventsReceiver)
        mapView.overlays.add(0, eventsOverlay)

        checkLocationPermissionAndEnable()
    }

    private fun updateZoomLevelDisplay() {
        val currentZoom = mapView.zoomLevelDouble
        val formattedZoom = String.format(Locale.getDefault(), "%.1f", currentZoom)
        optionsMenu?.findItem(R.id.action_zoom_level)?.title = formattedZoom
    }

    private fun showMapStyleDialog() {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        val options = if (isTc) {
            arrayOf("標準 (Standard)", "等高線地形圖 (OpenTopo)", "MapTiler OMT")
        } else {
            arrayOf("Standard (Mapnik)", "Topographic Terrain", "MapTiler OMT")
        }

        val title = if (isTc) "選擇地圖風格圖層" else "Select Map Style"

        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options, selectedTileSourceIndex) { dialog, which ->
                selectedTileSourceIndex = which
                applyTileSource(which)
                dialog.dismiss()
            }
            .setNegativeButton(if (isTc) "取消" else "Cancel", null)
            .show()
    }

    private fun applyTileSource(index: Int) {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        when (index) {
            0 -> {
                mapView.setTileSource(TileSourceFactory.MAPNIK)
                val msg = if (isTc) "地圖圖層已切換為：標準" else "Map style set to: Standard"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            1 -> {
                mapView.setTileSource(TileSourceFactory.OpenTopo)
                val msg = if (isTc) "地圖圖層已切換為：等高線地形圖" else "Map style set to: OpenTopo Terrain"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            2 -> {
                mapView.setTileSource(tileSourceMapTilerOmt)
                val msg = if (isTc) "地圖圖層已切換為：MapTiler OMT" else "Map style set to: MapTiler OMT"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        mapView.invalidate()
    }

    private fun showZoomSliderDialog() {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        val dialogView = layoutInflater.inflate(R.layout.dialog_zoom_slider, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_zoom_dialog_title)
        val tvValue = dialogView.findViewById<TextView>(R.id.tv_zoom_value_text)
        val slider = dialogView.findViewById<Slider>(R.id.slider_zoom)

        tvTitle.text = if (isTc) "調整地圖縮放 (Zoom Level)" else "Map Zoom Level"

        val rawZoom = mapView.zoomLevelDouble.toFloat().coerceIn(10.0f, 19.0f)
        val roundedZoom = ((rawZoom * 10f).roundToInt() / 10f).coerceIn(10.0f, 19.0f)
        slider.value = roundedZoom
        tvValue.text = String.format(Locale.getDefault(), "%.1f", roundedZoom)

        slider.addOnChangeListener { _, value, _ ->
            tvValue.text = String.format(Locale.getDefault(), "%.1f", value)
            mapView.controller.setZoom(value.toDouble())
            updateZoomLevelDisplay()
        }

        AlertDialog.Builder(this)
            .setView(dialogView)
            .setPositiveButton(if (isTc) "確定" else "OK", null)
            .show()
    }

    private fun showEditPostBoxDialog(postBox: PostBox) {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        val dialogView = layoutInflater.inflate(R.layout.dialog_edit_postbox, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_edit_dialog_title)
        val etBoxNum = dialogView.findViewById<EditText>(R.id.et_box_number)
        val etAddressTc = dialogView.findViewById<EditText>(R.id.et_address_tc)
        val etAddressEn = dialogView.findViewById<EditText>(R.id.et_address_en)
        val etDistrictTc = dialogView.findViewById<EditText>(R.id.et_district_tc)
        val etDistrictEn = dialogView.findViewById<EditText>(R.id.et_district_en)
        val etCollectionTime = dialogView.findViewById<EditText>(R.id.et_collection_time)
        val etLat = dialogView.findViewById<EditText>(R.id.et_latitude)
        val etLng = dialogView.findViewById<EditText>(R.id.et_longitude)
        val btnDelete = dialogView.findViewById<View>(R.id.btn_delete_postbox)

        tvTitle.text = if (isTc) "編輯郵箱資訊" else "Edit Post Box Info"
        etBoxNum.setText(postBox.getDisplayName(isTc))
        etAddressTc.setText(postBox.addressTc)
        etAddressEn.setText(postBox.addressEn)
        etDistrictTc.setText(postBox.districtTc)
        etDistrictEn.setText(postBox.districtEn)
        etCollectionTime.setText(postBox.getDisplayCollectionTime(isTc))
        etLat.setText(postBox.latitude.toString())
        etLng.setText(postBox.longitude.toString())

        btnDelete.visibility = View.VISIBLE
        val editDialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setPositiveButton(if (isTc) "儲存" else "Save") { _, _ ->
                val nameStr = etBoxNum.text.toString().ifBlank { postBox.nameEn }
                val addrTc = etAddressTc.text.toString().ifBlank { postBox.addressTc }
                val addrEn = etAddressEn.text.toString().ifBlank { postBox.addressEn }
                val distTc = etDistrictTc.text.toString().ifBlank { postBox.districtTc }
                val distEn = etDistrictEn.text.toString().ifBlank { postBox.districtEn }
                val collTime = etCollectionTime.text.toString().ifBlank { postBox.lastCollectionTimeTc }
                val lat = etLat.text.toString().toDoubleOrNull() ?: postBox.latitude
                val lng = etLng.text.toString().toDoubleOrNull() ?: postBox.longitude

                val updatedBox = postBox.copy(
                    nameTc = if (isTc) nameStr else postBox.nameTc,
                    nameEn = if (!isTc) nameStr else postBox.nameEn,
                    addressTc = addrTc,
                    addressEn = addrEn,
                    districtTc = distTc,
                    districtEn = distEn,
                    lastCollectionTimeTc = collTime,
                    lastCollectionTimeEn = collTime,
                    latitude = lat,
                    longitude = lng
                )

                viewModel.updatePostBox(updatedBox)
                val msg = if (isTc) "已成功儲存郵箱資訊！" else "Post box saved successfully!"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(if (isTc) "取消" else "Cancel", null)
            .create()

        btnDelete.setOnClickListener {
            val isTcCurrent = viewModel.uiState.value.isTraditionalChinese
            val boxName = postBox.getDisplayName(isTcCurrent)
            val delTitle = if (isTcCurrent) "刪除郵箱" else "Delete Post Box"
            val delMsg = if (isTcCurrent) "確定要刪除「$boxName」嗎？" else "Are you sure to delete '$boxName'?"
            val posText = if (isTcCurrent) "刪除" else "Delete"
            val negText = if (isTcCurrent) "取消" else "Cancel"

            AlertDialog.Builder(this)
                .setTitle(delTitle)
                .setMessage(delMsg)
                .setPositiveButton(posText) { _, _ ->
                    viewModel.deletePostBox(postBox.id)
                    editDialog.dismiss()
                    val msg = if (isTcCurrent) "已成功刪除郵箱！" else "Post box deleted successfully!"
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(negText, null)
                .show()
        }

        editDialog.show()
    }

    private fun showAddPostBoxDialog(lat: Double, lng: Double) {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        val dialogView = layoutInflater.inflate(R.layout.dialog_edit_postbox, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tv_edit_dialog_title)
        val etBoxNum = dialogView.findViewById<EditText>(R.id.et_box_number)
        val etAddressTc = dialogView.findViewById<EditText>(R.id.et_address_tc)
        val etAddressEn = dialogView.findViewById<EditText>(R.id.et_address_en)
        val etDistrictTc = dialogView.findViewById<EditText>(R.id.et_district_tc)
        val etDistrictEn = dialogView.findViewById<EditText>(R.id.et_district_en)
        val etCollectionTime = dialogView.findViewById<EditText>(R.id.et_collection_time)
        val etLat = dialogView.findViewById<EditText>(R.id.et_latitude)
        val etLng = dialogView.findViewById<EditText>(R.id.et_longitude)

        tvTitle.text = if (isTc) "新增郵箱地標" else "Add New Post Box"
        etLat.setText(String.format(Locale.US, "%.5f", lat))
        etLng.setText(String.format(Locale.US, "%.5f", lng))

        AlertDialog.Builder(this)
            .setView(dialogView)
            .setPositiveButton(if (isTc) "新增" else "Add") { _, _ ->
                val nameStr = etBoxNum.text.toString().ifBlank { if (isTc) "自訂新增郵箱" else "Custom Added Box" }
                val addrTc = etAddressTc.text.toString().ifBlank { "自訂地點" }
                val addrEn = etAddressEn.text.toString().ifBlank { "Custom Location" }
                val distTc = etDistrictTc.text.toString().ifBlank { "其他分區" }
                val distEn = etDistrictEn.text.toString().ifBlank { "OTHER" }
                val collTime = etCollectionTime.text.toString().ifBlank { "每日 15:00" }
                val newLat = etLat.text.toString().toDoubleOrNull() ?: lat
                val newLng = etLng.text.toString().toDoubleOrNull() ?: lng

                val newId = (viewModel.uiState.value.postBoxes.maxOfOrNull { it.id } ?: 1000) + 1

                val newBox = PostBox(
                    id = newId,
                    nameEn = nameStr,
                    nameTc = nameStr,
                    addressEn = addrEn,
                    addressTc = addrTc,
                    districtEn = distEn,
                    districtTc = distTc,
                    subDistrictEn = "",
                    subDistrictTc = "",
                    lastCollectionTimeEn = collTime,
                    lastCollectionTimeTc = collTime,
                    openingHoursEn = "",
                    openingHoursTc = "",
                    telephoneEn = "",
                    telephoneTc = "",
                    emailEn = "",
                    emailTc = "",
                    websiteEn = "",
                    websiteTc = "",
                    remarksEn = "",
                    remarksTc = "",
                    latitude = newLat,
                    longitude = newLng
                )

                viewModel.addPostBox(newBox)
                val msg = if (isTc) "已成功新增郵箱：$nameStr！" else "Added new box: $nameStr!"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(if (isTc) "取消" else "Cancel", null)
            .show()
    }

    private fun setupRecyclerView() {
        postBoxAdapter = PostBoxAdapter(isTc = true) { postBox ->
            viewModel.selectPostBox(postBox)
            focusOnPostBox(postBox)
        }
        binding.contentMain.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = postBoxAdapter
        }
    }

    private fun setupSearchView() {
        binding.contentMain.searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean {
                viewModel.setSearchQuery(query.orEmpty())
                return true
            }

            override fun onQueryTextChange(newText: String?): Boolean {
                viewModel.setSearchQuery(newText.orEmpty())
                return true
            }
        })
    }

    private fun setupDistrictChips(isTc: Boolean) {
        val districts = listOf(
            "ALL" to if (isTc) "全部地區" else "All Districts",
            "CENTRAL AND WESTERN" to if (isTc) "中西區" else "Central & Western",
            "EASTERN" to if (isTc) "東區" else "Eastern",
            "SOUTHERN" to if (isTc) "南區" else "Southern",
            "WAN CHAI" to if (isTc) "灣仔區" else "Wan Chai",
            "KOWLOON CITY" to if (isTc) "九龍城區" else "Kowloon City",
            "KWUN TONG" to if (isTc) "觀塘區" else "Kwun Tong",
            "SHAM SHUI PO" to if (isTc) "深水埗區" else "Sham Shui Po",
            "WONG TAI SIN" to if (isTc) "黃大仙區" else "Wong Tai Sin",
            "YAU TSIM MONG" to if (isTc) "油尖旺區" else "Yau Tsim Mong",
            "ISLANDS DISTRICT" to if (isTc) "離島區" else "Islands",
            "KWAI TSING" to if (isTc) "葵青區" else "Kwai Tsing",
            "NORTH" to if (isTc) "北區" else "North",
            "SAI KUNG" to if (isTc) "西貢區" else "Sai Kung",
            "SHA TIN" to if (isTc) "沙田區" else "Sha Tin",
            "TAI PO" to if (isTc) "大埔區" else "Tai Po",
            "TSUEN WAN" to if (isTc) "荃灣區" else "Tsuen Wan",
            "TUEN MUN" to if (isTc) "屯門區" else "Tuen Mun",
            "YUEN LONG" to if (isTc) "元朗區" else "Yuen Long"
        )

        val chipGroup = binding.contentMain.chipGroupDistrict
        val selectedCode = viewModel.uiState.value.selectedDistrict
        chipGroup.removeAllViews()

        val activeBgColor = "#D32F2F".toColorInt()
        val inactiveBgColor = "#2A2A2A".toColorInt()
        val activeTextColor = "#FFFFFF".toColorInt()
        val inactiveTextColor = "#E0E0E0".toColorInt()
        val strokeColor = "#383838".toColorInt()

        districts.forEach { (code, label) ->
            val chipBackgroundColorStateList = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(
                    activeBgColor,
                    inactiveBgColor
                )
            )
            val chipTextColorStateList = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf()
                ),
                intArrayOf(
                    activeTextColor,
                    inactiveTextColor
                )
            )

            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = code == selectedCode
                chipBackgroundColor = chipBackgroundColorStateList
                setTextColor(chipTextColorStateList)
                chipStrokeWidth = 2f
                chipStrokeColor = ColorStateList.valueOf(strokeColor)
                setOnClickListener {
                    viewModel.setDistrictFilter(code)
                }
            }
            chipGroup.addView(chip)
        }
    }

    private fun setupFabButtons() {
        // Bottom-Left FABs
        binding.fabPlannedRoute.setOnClickListener {
            viewModel.togglePlannedRouteActive()
            val isActive = viewModel.uiState.value.isPlannedRouteActive
            val isTc = viewModel.uiState.value.isTraditionalChinese
            val count = viewModel.uiState.value.plannedPostBoxes.size
            val msg = if (isActive) {
                if (isTc) "已開啟預定路徑模式 ($count 個目標)" else "Planned route ON ($count targets)"
            } else {
                if (isTc) "已關閉預定路徑模式" else "Planned route OFF"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        binding.fabSequenceList.setOnClickListener {
            val sheet = SequenceListBottomSheet.newInstance()
            sheet.show(supportFragmentManager, "sequence_list")
        }

        // Bottom-Right FABs
        binding.fabTracking.setOnClickListener {
            val isCurrentlyTracking = trackingService?.trackingState?.value?.isTracking ?: false
            if (isCurrentlyTracking) {
                stopTrackingAndSave()
            } else {
                startTracking()
            }
        }

        binding.fabLocation.setOnClickListener {
            if (myLocationOverlay?.isMyLocationEnabled == true && myLocationOverlay?.myLocation != null) {
                mapView.controller.animateTo(myLocationOverlay!!.myLocation, 16.0, 1000L)
            } else {
                checkLocationPermissionAndEnable()
            }
        }

        binding.fabViewMode.setOnClickListener {
            viewModel.toggleViewMode()
        }
    }

    private fun startTracking() {
        if (!hasLocationPermission()) {
            checkLocationPermissionAndEnable()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val intent = Intent(this, GpsTrackingService::class.java).apply {
            action = GpsTrackingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, serviceConnection, BIND_AUTO_CREATE)

        val isTc = viewModel.uiState.value.isTraditionalChinese
        val msg = if (isTc) "已開啟背景 GPS 行山/路徑軌跡記錄..." else "Background GPS tracking started..."
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun stopTrackingAndSave() {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        val record = trackingService?.stopTrackingInternal()

        if (isServiceBound) {
            unbindService(serviceConnection)
            isServiceBound = false
        }
        trackingService = null

        activePolyline?.let { mapView.overlays.remove(it) }
        activePolyline = null
        mapView.invalidate()

        if ((record == null) || (record.points.size < 2)) {
            val msg = if (isTc) "記錄點或移動距離過少，未儲存" else "Track points too few to save"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }

        val defaultTitle = if (isTc) {
            "軌跡 " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(record.startTime))
        } else {
            "Track " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(record.startTime))
        }
        val input = EditText(this).apply {
            setText(defaultTitle)
            setSelection(defaultTitle.length)
        }

        val title = if (isTc) "儲存 GPS 行山軌跡" else "Save Track"
        val message = if (isTc) {
            "總距離: ${record.getFormattedDistance()}\n花費時間: ${record.getFormattedDuration()}\n記錄點: ${record.points.size} 個\n請輸入軌跡名稱:"
        } else {
            "Distance: ${record.getFormattedDistance()}\nDuration: ${record.getFormattedDuration()}\nPoints: ${record.points.size}\nEnter track title:"
        }
        val posBtn = if (isTc) "儲存" else "Save"
        val negBtn = if (isTc) "取消" else "Cancel"

        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setView(input)
            .setPositiveButton(posBtn) { _, _ ->
                val titleStr = input.text.toString().ifBlank { defaultTitle }
                val finalRecord = record.copy(title = titleStr)

                lifecycleScope.launch {
                    trackRepository.saveTrack(finalRecord)
                    val toastMsg = if (isTc) "軌跡已成功儲存！(${finalRecord.getFormattedDistance()})" else "Track saved! (${finalRecord.getFormattedDistance()})"
                    Toast.makeText(this@MainActivity, toastMsg, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(negBtn, null)
            .show()
    }

    private fun observeTrackingService() {
        val service = trackingService ?: return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                service.trackingState.collect { state ->
                    updateTrackingUiAndOverlay(state)
                }
            }
        }
    }

    private fun updateTrackingUiAndOverlay(state: TrackingState) {
        if (state.isTracking) {
            binding.fabTracking.setImageResource(R.drawable.ic_record_stop)
            binding.fabTracking.imageTintList = ColorStateList.valueOf("#4CAF50".toColorInt())

            val trackColor = if (useRedTrackingLine) "#FF1744".toColorInt() else "#00E676".toColorInt()
            val geoPoints = state.points.map { GeoPoint(it.latitude, it.longitude) }

            if (activePolyline == null) {
                activePolyline = Polyline(mapView).apply {
                    outlinePaint.color = trackColor
                    outlinePaint.strokeWidth = 14f
                }
                mapView.overlays.add(activePolyline)
            } else {
                activePolyline?.outlinePaint?.color = trackColor
            }
            activePolyline?.setPoints(geoPoints)
            mapView.invalidate()
        } else {
            binding.fabTracking.setImageResource(R.drawable.ic_record_start)
            binding.fabTracking.imageTintList = ColorStateList.valueOf("#D32F2F".toColorInt())
        }
    }

    private fun showTrackOnMap(track: TrackRecord) {
        if (track.points.isEmpty()) return

        val isTc = viewModel.uiState.value.isTraditionalChinese

        // Clear previous displayed history polyline & markers
        displayedHistoryPolyline?.let { mapView.overlays.remove(it) }
        historyMarkers.forEach { mapView.overlays.remove(it) }
        historyMarkers.clear()

        val geoPoints = track.points.map { GeoPoint(it.latitude, it.longitude) }

        // Create cyan history polyline
        displayedHistoryPolyline = Polyline(mapView).apply {
            outlinePaint.color = "#40C4FF".toColorInt()
            outlinePaint.strokeWidth = 14f
            setPoints(geoPoints)
        }
        mapView.overlays.add(displayedHistoryPolyline)

        val startDrawable = AppCompatResources.getDrawable(this, R.drawable.ic_marker_start)
        val endDrawable = AppCompatResources.getDrawable(this, R.drawable.ic_marker_end)

        // Start marker (Green Pin)
        val startTitle = if (isTc) "起點: ${track.title}" else "Start: ${track.title}"
        val startMarker = Marker(mapView).apply {
            position = geoPoints.first()
            title = startTitle
            icon = startDrawable
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        // End marker (Red Pin)
        val endTitle = if (isTc) "終點: ${track.getFormattedDistance()}" else "End: ${track.getFormattedDistance()}"
        val endMarker = Marker(mapView).apply {
            position = geoPoints.last()
            title = endTitle
            icon = endDrawable
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }

        mapView.overlays.add(startMarker)
        mapView.overlays.add(endMarker)
        historyMarkers.add(startMarker)
        historyMarkers.add(endMarker)

        // Zoom map to fit the track
        val boundingBox = BoundingBox.fromGeoPoints(geoPoints)
        mapView.zoomToBoundingBox(boundingBox, true, 100)

        val toastMsg = if (isTc) "已在地圖上顯示軌跡：${track.title}" else "Showing track on map: ${track.title}"
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun clearDisplayedHistoryTrack() {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        displayedHistoryPolyline?.let { mapView.overlays.remove(it) }
        displayedHistoryPolyline = null
        historyMarkers.forEach { mapView.overlays.remove(it) }
        historyMarkers.clear()
        mapView.invalidate()
        val msg = if (isTc) "已隱藏地圖顯示的歷史軌跡" else "Hidden displayed track from map"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkLocationPermissionAndEnable() {
        if (hasLocationPermission()) {
            enableMyLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun enableMyLocation() {
        if (myLocationOverlay == null) {
            myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(this), mapView)
            mapView.overlays.add(myLocationOverlay)
        }
        myLocationOverlay?.enableMyLocation()
        myLocationOverlay?.enableFollowLocation()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderUiState(state)
                }
            }
        }
    }

    private fun renderUiState(state: UiState) {
        // 1. Update Monolingual Language Texts
        updateLanguageUi(state.isTraditionalChinese)

        // 2. Loading
        binding.contentMain.progressIndicator.visibility = if (state.isLoading) View.VISIBLE else View.GONE

        // 3. View Mode
        if (state.viewMode == ViewMode.MAP) {
            binding.contentMain.mapView.visibility = View.VISIBLE
            binding.contentMain.recyclerView.visibility = View.GONE
            binding.fabViewMode.setImageResource(R.drawable.ic_list)
        } else {
            binding.contentMain.mapView.visibility = View.GONE
            binding.contentMain.recyclerView.visibility = View.VISIBLE
            binding.fabViewMode.setImageResource(R.drawable.ic_map)
        }

        // 4. Status Count
        val countText = if (state.isTraditionalChinese) {
            "已顯示 ${state.filteredPostBoxes.size} 個郵箱" + if (state.isEditModeEnabled) " (編輯模式中)" else ""
        } else {
            "Showing ${state.filteredPostBoxes.size} boxes" + if (state.isEditModeEnabled) " (Edit Mode)" else ""
        }
        binding.contentMain.tvStatusCount.text = countText

        // 5. Update List & Map Markers
        postBoxAdapter.updateLanguage(state.isTraditionalChinese)
        postBoxAdapter.submitList(state.filteredPostBoxes)

        updateMapMarkers(state.filteredPostBoxes, state.isTraditionalChinese)
        updatePlannedRouteOverlay(state.plannedPostBoxes, state.isPlannedRouteActive, state.isTraditionalChinese)

        // 6. Error message snackbar
        state.errorMessage?.let { msg ->
            val retryText = if (state.isTraditionalChinese) "重試" else "Retry"
            Snackbar.make(binding.main, msg, Snackbar.LENGTH_LONG)
                .setAction(retryText) { viewModel.loadPostBoxes(forceRefresh = true) }
                .show()
        }

        // 7. Selected PostBox Bottom Sheet
        state.selectedPostBox?.let { postBox ->
            val existingSheet = supportFragmentManager.findFragmentByTag("post_box_detail") as? PostBoxDetailBottomSheet
            if (existingSheet == null) {
                val sheet = PostBoxDetailBottomSheet.newInstance(postBox, state.isTraditionalChinese, state.isEditModeEnabled).apply {
                    onDismissListener = {
                        viewModel.selectPostBox(null)
                    }
                    onAddToPlannedRouteListener = { box ->
                        viewModel.addPostBoxToPlannedRoute(box)
                        val num = viewModel.uiState.value.plannedPostBoxes.size
                        val name = box.getDisplayName(state.isTraditionalChinese)
                        val toastMsg = if (state.isTraditionalChinese) "已加入預定順序 #$num：$name" else "Added to planned sequence #$num: $name"
                        Toast.makeText(this@MainActivity, toastMsg, Toast.LENGTH_SHORT).show()
                    }
                    onEditPostBoxListener = { box ->
                        showEditPostBoxDialog(box)
                    }
                }
                sheet.show(supportFragmentManager, "post_box_detail")
            }
        } ?: run {
            val existingSheet = supportFragmentManager.findFragmentByTag("post_box_detail") as? PostBoxDetailBottomSheet
            existingSheet?.dismissAllowingStateLoss()
        }
    }

    private fun updateLanguageUi(isTc: Boolean) {
        supportActionBar?.title = if (isTc) "香港郵箱地圖" else "HK Post Box Map"
        binding.contentMain.searchView.queryHint = if (isTc) "搜尋郵箱編號、地址或地區..." else "Search box no., address, district..."

        updateZoomLevelDisplay()

        optionsMenu?.findItem(R.id.action_map_style)?.title = if (isTc) "地圖風格" else "Map Style"
        optionsMenu?.findItem(R.id.action_track_history)?.title = if (isTc) "查看軌跡記錄" else "Track History"
        optionsMenu?.findItem(R.id.action_settings)?.title = if (isTc) "設定" else "Settings"

        setupDistrictChips(isTc)
    }

    private fun updateMapMarkers(postBoxes: List<PostBox>, isTc: Boolean) {
        // Clear previous markers except location overlay, active polyline, history polyline and history/planned markers
        val overlaysToRemove = mapView.overlays.asSequence().filterIsInstance<Marker>().filter {
            it !in historyMarkers && it !in plannedRouteMarkers
        }.toSet()
        mapView.overlays.removeAll(overlaysToRemove)

        val postboxDrawable = AppCompatResources.getDrawable(this, R.drawable.ic_postbox)
        val isEditMode = viewModel.uiState.value.isEditModeEnabled

        for (postBox in postBoxes) {
            val marker = Marker(mapView).apply {
                position = GeoPoint(postBox.latitude, postBox.longitude)
                title = postBox.getDisplayName(isTc)
                snippet = postBox.getDisplayAddress(isTc)
                icon = postboxDrawable
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)

                isDraggable = isEditMode
                if (isEditMode) {
                    setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                        override fun onMarkerDragStart(m: Marker?) {}
                        override fun onMarkerDrag(m: Marker?) {}
                        override fun onMarkerDragEnd(m: Marker?) {
                            if (m != null) {
                                val newLat = m.position.latitude
                                val newLng = m.position.longitude
                                val updated = postBox.copy(latitude = newLat, longitude = newLng)
                                viewModel.updatePostBox(updated)
                                val msg = if (isTc) "已更新郵箱位置：${updated.getDisplayName(true)}\n(${String.format(Locale.US, "%.5f", newLat)}, ${String.format(Locale.US, "%.5f", newLng)})" else "Updated box position: ${updated.getDisplayName(false)}"
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    })
                }

                setOnMarkerClickListener { m, _ ->
                    viewModel.selectPostBox(postBox)
                    m.showInfoWindow()
                    true
                }
            }
            mapView.overlays.add(marker)
        }

        // Re-ensure displayed history polyline & markers stay persistent on map
        displayedHistoryPolyline?.let {
            if (!mapView.overlays.contains(it)) {
                mapView.overlays.add(it)
            }
        }
        historyMarkers.forEach {
            if (!mapView.overlays.contains(it)) {
                mapView.overlays.add(it)
            }
        }

        mapView.invalidate()
    }

    private fun updatePlannedRouteOverlay(plannedBoxes: List<PostBox>, isActive: Boolean, isTc: Boolean) {
        plannedRoutePolyline?.let { mapView.overlays.remove(it) }
        plannedRouteMarkers.forEach { mapView.overlays.remove(it) }
        plannedRouteMarkers.clear()

        if (!isActive || plannedBoxes.isEmpty()) {
            binding.fabPlannedRoute.imageTintList = ColorStateList.valueOf("#757575".toColorInt())
            mapView.invalidate()
            return
        }

        binding.fabPlannedRoute.imageTintList = ColorStateList.valueOf("#FF6F00".toColorInt())

        val geoPoints = plannedBoxes.map { GeoPoint(it.latitude, it.longitude) }

        if (geoPoints.size >= 2) {
            plannedRoutePolyline = Polyline(mapView).apply {
                outlinePaint.color = "#FFB300".toColorInt()
                outlinePaint.strokeWidth = 14f
                setPoints(geoPoints)
            }
            mapView.overlays.add(plannedRoutePolyline)
        }

        // Add sequence badges on map
        plannedBoxes.forEachIndexed { index, postBox ->
            val sequenceMarker = Marker(mapView).apply {
                position = GeoPoint(postBox.latitude, postBox.longitude)
                title = if (isTc) "目標 #${index + 1}: ${postBox.getDisplayName(true)}" else "Target #${index + 1}: ${postBox.getDisplayName(false)}"
                snippet = postBox.getDisplayAddress(isTc)
                icon = createSequenceMarkerIcon(index + 1)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { m, _ ->
                    viewModel.selectPostBox(postBox)
                    m.showInfoWindow()
                    true
                }
            }
            mapView.overlays.add(sequenceMarker)
            plannedRouteMarkers.add(sequenceMarker)
        }
        mapView.invalidate()
    }

    private fun createSequenceMarkerIcon(sequenceNum: Int): Drawable {
        val size = (36 * resources.displayMetrics.density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#FFB300".toColorInt()
            style = Paint.Style.FILL
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bgPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f * resources.displayMetrics.density
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 2f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#121212".toColorInt()
            textSize = 16f * resources.displayMetrics.density
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val yPos = size / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(sequenceNum.toString(), size / 2f, yPos, textPaint)

        return bitmap.toDrawable(resources)
    }

    private fun focusOnPostBox(postBox: PostBox) {
        mapView.controller.animateTo(GeoPoint(postBox.latitude, postBox.longitude), 16.0, 800L)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)
        optionsMenu = menu
        updateLanguageUi(viewModel.uiState.value.isTraditionalChinese)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val isTc = viewModel.uiState.value.isTraditionalChinese
        return when (item.itemId) {
            R.id.action_map_style -> {
                showMapStyleDialog()
                true
            }
            R.id.action_zoom_level -> {
                showZoomSliderDialog()
                true
            }
            R.id.action_settings -> {
                val sheet = SettingsBottomSheet.newInstance(useRedTrackingLine).apply {
                    onToggleTrackColorListener = { isRed ->
                        useRedTrackingLine = isRed
                        val color = if (useRedTrackingLine) "#FF1744".toColorInt() else "#00E676".toColorInt()
                        activePolyline?.outlinePaint?.color = color
                        mapView.invalidate()
                        updateLanguageUi(viewModel.uiState.value.isTraditionalChinese)
                    }
                    onRefreshDataListener = {
                        viewModel.loadPostBoxes(forceRefresh = true)
                        val msg = if (isTc) "正在線上更新 CSDI 郵箱數據... (已重置本機編輯)" else "Refreshing CSDI data online... (Reset edits)"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                sheet.show(supportFragmentManager, "settings")
                true
            }
            R.id.action_track_history -> {
                val sheet = TrackHistoryBottomSheet.newInstance(isTc).apply {
                    onSelectTrackListener = { track ->
                        showTrackOnMap(track)
                    }
                    onClearDisplayedTrackListener = {
                        clearDisplayedHistoryTrack()
                    }
                }
                sheet.show(supportFragmentManager, "track_history")
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }
}
