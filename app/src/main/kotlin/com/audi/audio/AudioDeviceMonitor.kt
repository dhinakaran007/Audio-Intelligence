package com.audi.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.audi.model.OutputDeviceInfo
import com.audi.model.OutputDeviceType
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors connected audio output devices, active media playback routing, Bluetooth A2DP
 * codec/bitrate details via [AudioManager] and [BluetoothA2dp], and USB DAC hardware
 * descriptors / live stream format via [UsbAudioInspector].
 */
class AudioDeviceMonitor(context: Context) {

  private val appContext = context.applicationContext
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val usbAudioInspector = UsbAudioInspector(appContext)
  private val mainHandler = Handler(Looper.getMainLooper())
  private val usbExecutor = Executors.newSingleThreadExecutor()
  private val usbProbeInFlight = AtomicBoolean(false)
  private val usbProbePending = AtomicBoolean(false)

  private val _outputDevices = MutableStateFlow<List<OutputDeviceInfo>>(emptyList())
  val outputDevices: StateFlow<List<OutputDeviceInfo>> = _outputDevices.asStateFlow()

  private val _activeOutputDevice = MutableStateFlow<OutputDeviceInfo?>(null)
  val activeOutputDevice: StateFlow<OutputDeviceInfo?> = _activeOutputDevice.asStateFlow()

  private val _isPlaybackActive = MutableStateFlow(false)
  val isPlaybackActive: StateFlow<Boolean> = _isPlaybackActive.asStateFlow()

  private val _hasBluetoothPermission = MutableStateFlow(false)
  val hasBluetoothPermission: StateFlow<Boolean> = _hasBluetoothPermission.asStateFlow()

  private val _needsUsbPermission = MutableStateFlow(false)
  val needsUsbPermission: StateFlow<Boolean> = _needsUsbPermission.asStateFlow()

  private var routedDeviceId: Int? = null
  private var bluetoothA2dpProxy: BluetoothA2dp? = null
  private var cachedBluetoothDeviceName: String? = null
  private var cachedBluetoothCodecName: String? = null
  private var cachedBluetoothBitrateKbps: Int? = null
  private var cachedBluetoothSampleRateHz: Int? = null
  private var cachedBluetoothBitDepth: Int? = null
  private var isBluetoothBitrateExact: Boolean = false
  @Volatile private var cachedUsbDetails: UsbAudioDetails? = null
  private var isStarted = false

  private val audioDeviceCallback = object : AudioDeviceCallback() {
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
      refresh()
    }

    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
      refresh()
    }
  }

  private val playbackCallback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    object : AudioManager.AudioPlaybackCallback() {
      override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
        updateFromPlaybackConfigs(configs.orEmpty())
      }
    }
  } else {
    null
  }

  private val bluetoothReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      when (intent?.action) {
        BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
        BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> refresh()
      }
    }
  }

  private val usbReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      when (intent?.action) {
        ACTION_USB_PERMISSION -> {
          val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
          if (granted) {
            scheduleUsbProbe()
          }
          refreshDevicesSnapshot()
        }
        UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
          scheduleUsbProbe()
          refresh()
        }
        UsbManager.ACTION_USB_DEVICE_DETACHED -> {
          cachedUsbDetails = null
          _needsUsbPermission.value = false
          refresh()
        }
      }
    }
  }

  private val bluetoothProfileListener = object : BluetoothProfile.ServiceListener {
    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
      if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
        bluetoothA2dpProxy = proxy
        updateBluetoothCodecInfo()
        refreshDevicesSnapshot()
      }
    }

    override fun onServiceDisconnected(profile: Int) {
      if (profile == BluetoothProfile.A2DP) {
        bluetoothA2dpProxy = null
        clearCachedBluetoothInfo()
        refreshDevicesSnapshot()
      }
    }
  }

  fun start() {
    if (isStarted) {
      refresh()
      return
    }
    isStarted = true
    audioManager.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playbackCallback != null) {
      audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
    }
    val btFilter = IntentFilter().apply {
      addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
      addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
    }
    ContextCompat.registerReceiver(
      appContext,
      bluetoothReceiver,
      btFilter,
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    val usbFilter = IntentFilter().apply {
      addAction(ACTION_USB_PERMISSION)
      addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
      addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
    }
    ContextCompat.registerReceiver(
      appContext,
      usbReceiver,
      usbFilter,
      ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    bindBluetoothA2dpProxy()
    refresh()
  }

  fun stop() {
    if (!isStarted) return
    isStarted = false
    audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && playbackCallback != null) {
      audioManager.unregisterAudioPlaybackCallback(playbackCallback)
    }
    runCatching { appContext.unregisterReceiver(bluetoothReceiver) }
    runCatching { appContext.unregisterReceiver(usbReceiver) }
    unbindBluetoothA2dpProxy()
  }

  fun requestUsbPermission() {
    val preferredName = _outputDevices.value
      .firstOrNull { it.type == OutputDeviceType.USB_AUDIO }
      ?.name
    val device = usbAudioInspector.findUsbAudioDevice(preferredName) ?: return
    if (usbAudioInspector.hasPermission(device)) {
      scheduleUsbProbe()
    } else {
      usbAudioInspector.requestPermission(device, ACTION_USB_PERMISSION)
    }
  }

  fun refresh() {
    val btGranted = hasBluetoothConnectPermission()
    _hasBluetoothPermission.value = btGranted
    if (btGranted && bluetoothA2dpProxy == null && isStarted) {
      bindBluetoothA2dpProxy()
    }
    updateBluetoothCodecInfo()
    scheduleUsbProbe()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      updateFromPlaybackConfigs(audioManager.activePlaybackConfigurations)
    } else {
      _isPlaybackActive.value = audioManager.isMusicActive
      routedDeviceId = null
      refreshDevicesSnapshot()
    }
  }

  private fun updateFromPlaybackConfigs(configs: List<AudioPlaybackConfiguration>) {
    val mediaConfigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      configs.filter { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
    } else {
      configs
    }
    val wasActive = _isPlaybackActive.value
    val isNowActive = mediaConfigs.isNotEmpty() || audioManager.isMusicActive
    _isPlaybackActive.value = isNowActive

    routedDeviceId = resolveRoutedMediaDeviceId(mediaConfigs)
    if (wasActive != isNowActive) {
      scheduleUsbProbe()
    }
    refreshDevicesSnapshot()
  }

  private fun scheduleUsbProbe() {
    if (!isStarted) return
    if (!usbProbeInFlight.compareAndSet(false, true)) {
      usbProbePending.set(true)
      return
    }
    val preferredName = _outputDevices.value
      .firstOrNull { it.type == OutputDeviceType.USB_AUDIO }
      ?.name
    usbExecutor.execute {
      try {
        val details = runCatching { usbAudioInspector.inspect(preferredName) }.getOrNull()
        mainHandler.post {
          if (!isStarted) return@post
          cachedUsbDetails = details
          _needsUsbPermission.value = details != null && !details.hasPermission
          refreshDevicesSnapshot()
        }
      } finally {
        usbProbeInFlight.set(false)
        if (usbProbePending.compareAndSet(true, false) && isStarted) {
          scheduleUsbProbe()
        }
      }
    }
  }

  private fun resolveRoutedMediaDeviceId(mediaConfigs: List<AudioPlaybackConfiguration>): Int? {
    // API 33+: directly ask AudioManager which output device handles USAGE_MEDIA
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val mediaAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
      val routed = runCatching {
        audioManager.getAudioDevicesForAttributes(mediaAttributes)
      }.getOrNull().orEmpty()
      val preferred = routed.firstOrNull { isUserRelevantOutput(it.type) } ?: routed.firstOrNull()
      if (preferred != null) return preferred.id
    }

    // API 28-32: read audioDeviceInfo from active USAGE_MEDIA playback configurations
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      @Suppress("DEPRECATION")
      val fromConfig = mediaConfigs
        .asSequence()
        .mapNotNull { runCatching { it.audioDeviceInfo }.getOrNull() }
        .firstOrNull { isUserRelevantOutput(it.type) }
      if (fromConfig != null) return fromConfig.id
    }

    return null
  }

  private fun refreshDevicesSnapshot() {
    val rawDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    val filteredDevices = rawDevices.filter { isUserRelevantOutput(it.type) }
    val candidates = filteredDevices.ifEmpty { rawDevices }

    // Exclude SCO voice-call endpoints when A2DP media endpoint is present
    val hasA2dp = candidates.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    val displayCandidates = if (hasA2dp) {
      candidates.filterNot { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
    } else {
      candidates
    }

    val preferredActiveId = routedDeviceId?.takeIf { id ->
      displayCandidates.any { it.id == id }
    } ?: selectPrimaryDeviceId(displayCandidates)

    val mapped = displayCandidates.map { device ->
      mapDevice(device, isActive = device.id == preferredActiveId)
    }

    _outputDevices.value = mapped
    _activeOutputDevice.value = mapped.firstOrNull { it.isActive } ?: mapped.firstOrNull()
  }

  private fun selectPrimaryDeviceId(devices: List<AudioDeviceInfo>): Int? {
    val typePriority = listOf(
      AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
      AudioDeviceInfo.TYPE_BLE_HEADSET,
      AudioDeviceInfo.TYPE_BLE_SPEAKER,
      AudioDeviceInfo.TYPE_USB_HEADSET,
      AudioDeviceInfo.TYPE_USB_DEVICE,
      AudioDeviceInfo.TYPE_WIRED_HEADSET,
      AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
      AudioDeviceInfo.TYPE_LINE_DIGITAL,
      AudioDeviceInfo.TYPE_LINE_ANALOG,
      AudioDeviceInfo.TYPE_HDMI,
      AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
      AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    )
    for (rawType in typePriority) {
      val match = devices.firstOrNull { it.type == rawType }
      if (match != null) return match.id
    }
    return devices.firstOrNull()?.id
  }

  private fun mapDevice(device: AudioDeviceInfo, isActive: Boolean): OutputDeviceInfo {
    val deviceType = mapDeviceType(device.type)
    val rawName = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    val name = when {
      deviceType == OutputDeviceType.BLUETOOTH && !cachedBluetoothDeviceName.isNullOrBlank() ->
        cachedBluetoothDeviceName!!
      rawName != null -> rawName
      else -> deviceType.label
    }

    val rawSampleRates = device.sampleRates.sorted()
    val channelCounts = device.channelCounts.sorted()
    val encodingLabels = device.encodings.map(::mapEncodingName).distinct()
    val hardwareMaxBitDepth = inferHardwareBitDepth(device.encodings)
    val channels = channelCounts.maxOrNull()?.coerceAtMost(2) ?: 2

    val usbDetails = if (deviceType == OutputDeviceType.USB_AUDIO) cachedUsbDetails else null
    val sampleRates = if (deviceType == OutputDeviceType.USB_AUDIO &&
      !usbDetails?.supportedSampleRatesHz.isNullOrEmpty()
    ) {
      usbDetails!!.supportedSampleRatesHz
    } else {
      rawSampleRates
    }
    val hardwareMaxSampleRate = sampleRates.maxOrNull()

    val btCodec: String?
    val activeSampleRate: Int
    val activeBitDepth: Int
    val activeChannels: Int
    val streamingBitrate: Int
    val isEstimated: Boolean
    val isLiveExact: Boolean
    val bitrateSourceLabel: String

    if (deviceType == OutputDeviceType.BLUETOOTH) {
      btCodec = cachedBluetoothCodecName ?: inferBluetoothCodecFromDevice(device)
      activeSampleRate = cachedBluetoothSampleRateHz
        ?: sampleRates.firstOrNull { it == 48_000 || it == 44_100 }
        ?: hardwareMaxSampleRate
        ?: 44_100
      activeBitDepth = cachedBluetoothBitDepth ?: 16
      activeChannels = channels
      streamingBitrate = cachedBluetoothBitrateKbps ?: estimateBluetoothBitrateKbps(btCodec) ?: 328
      isEstimated = !isBluetoothBitrateExact
      isLiveExact = isBluetoothBitrateExact
      bitrateSourceLabel = if (isBluetoothBitrateExact) "LDAC (live)" else "Codec estimate"
    } else if (deviceType == OutputDeviceType.USB_AUDIO) {
      btCodec = null
      val usbChannels = usbDetails?.activeChannels?.takeIf { it > 0 } ?: channels
      val usbMaxBitDepth = usbDetails?.maxBitDepth ?: hardwareMaxBitDepth
      val mixerSampleRate = readOutputMixerSampleRateHz()
      val hasBrokenPolicyRates = rawSampleRates.isEmpty() || rawSampleRates.all { it <= 16_000 }

      when {
        usbDetails?.liveSampleRateHz != null && usbDetails.activeBitDepth != null -> {
          activeSampleRate = usbDetails.liveSampleRateHz
          activeBitDepth = usbDetails.activeBitDepth
          activeChannels = usbChannels
          isEstimated = false
          isLiveExact = true
          bitrateSourceLabel = "USB hardware (live)"
        }

        usbDetails?.liveSampleRateHz != null -> {
          activeSampleRate = usbDetails.liveSampleRateHz
          activeBitDepth = usbMaxBitDepth
          activeChannels = channels
          isEstimated = true
          isLiveExact = false
          bitrateSourceLabel = if (usbDetails.isStreamingActive == false) {
            "USB DAC idle (clock)"
          } else {
            "USB clock rate (est.)"
          }
        }

        else -> {
          activeSampleRate = mixerSampleRate
            ?: if (hasBrokenPolicyRates) 48_000 else (hardwareMaxSampleRate ?: 48_000)
          activeBitDepth = usbMaxBitDepth
          activeChannels = channels
          isEstimated = true
          isLiveExact = false
          bitrateSourceLabel = if (mixerSampleRate != null) {
            "Android mixer (est.)"
          } else {
            "HAL capability (est.)"
          }
        }
      }

      streamingBitrate = AudioQualityCalculator.estimatePcmBitrateKbps(
        sampleRateHz = activeSampleRate,
        bitDepth = activeBitDepth,
        channelCount = activeChannels,
      )
    } else {
      // Built-in speaker & 3.5mm wired headphones run through Android's standard 48 kHz / 16-bit mixer
      btCodec = null
      activeSampleRate = when {
        sampleRates.contains(48_000) -> 48_000
        sampleRates.contains(44_100) -> 44_100
        else -> hardwareMaxSampleRate ?: 48_000
      }
      activeBitDepth = 16
      activeChannels = channels
      streamingBitrate = AudioQualityCalculator.estimatePcmBitrateKbps(
        sampleRateHz = activeSampleRate,
        bitDepth = activeBitDepth,
        channelCount = activeChannels,
      )
      isEstimated = false
      isLiveExact = false
      bitrateSourceLabel = "Android mixer"
    }

    val qualityTier = AudioQualityCalculator.classifyTierByBitrate(streamingBitrate)

    return OutputDeviceInfo(
      id = device.id,
      name = name,
      type = deviceType,
      isActive = isActive,
      sampleRatesHz = sampleRates,
      channelCounts = listOf(activeChannels).takeIf { deviceType == OutputDeviceType.USB_AUDIO && isLiveExact }
        ?: channelCounts,
      encodings = encodingLabels,
      maxSampleRateHz = hardwareMaxSampleRate,
      activeSampleRateHz = activeSampleRate,
      bitDepth = activeBitDepth,
      streamingBitrateKbps = streamingBitrate,
      qualityTier = qualityTier,
      bluetoothCodec = btCodec,
      isEstimatedBitrate = isEstimated,
      bitrateSourceLabel = bitrateSourceLabel,
      isBitrateLiveExact = isLiveExact,
      supportedBitDepths = usbDetails?.supportedBitDepths.orEmpty(),
      usbProtocolLabel = usbDetails?.protocolLabel,
      isUsbStreamingActive = usbDetails?.isStreamingActive,
      needsUsbPermission = usbDetails != null && !usbDetails.hasPermission,
    )
  }

  private fun readOutputMixerSampleRateHz(): Int? {
    return audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
      ?.toIntOrNull()
      ?.takeIf { it >= 8_000 }
  }

  private fun inferBluetoothCodecFromDevice(device: AudioDeviceInfo): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
        device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
    ) {
      return "LC3"
    }
    return when {
      device.encodings.contains(AudioFormat.ENCODING_AAC_LC) -> "AAC"
      device.encodings.contains(AudioFormat.ENCODING_OPUS) -> "OPUS"
      device.encodings.contains(AudioFormat.ENCODING_MP3) -> "MP3"
      else -> "SBC"
    }
  }

  private fun isUserRelevantOutput(type: Int): Boolean = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_HDMI,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL -> true
    else -> false
  }

  private fun mapDeviceType(type: Int): OutputDeviceType = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> OutputDeviceType.SPEAKER

    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL -> OutputDeviceType.WIRED_HEADPHONES

    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_HEARING_AID -> OutputDeviceType.BLUETOOTH

    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_ACCESSORY -> OutputDeviceType.USB_AUDIO

    else -> OutputDeviceType.OTHER
  }

  private fun inferHardwareBitDepth(encodings: IntArray): Int = when {
    encodings.contains(AudioFormat.ENCODING_PCM_FLOAT) -> 32
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      encodings.contains(AudioFormat.ENCODING_PCM_32BIT) -> 32
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
      encodings.contains(AudioFormat.ENCODING_PCM_24BIT_PACKED) -> 24
    encodings.contains(AudioFormat.ENCODING_PCM_16BIT) -> 16
    encodings.contains(AudioFormat.ENCODING_PCM_8BIT) -> 8
    else -> 16
  }

  private fun mapEncodingName(encoding: Int): String = when (encoding) {
    AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
    AudioFormat.ENCODING_PCM_8BIT -> "PCM 8-bit"
    AudioFormat.ENCODING_PCM_FLOAT -> "PCM Float"
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM 24-bit"
    AudioFormat.ENCODING_PCM_32BIT -> "PCM 32-bit"
    AudioFormat.ENCODING_AAC_LC -> "AAC LC"
    AudioFormat.ENCODING_AAC_HE_V1 -> "HE-AAC v1"
    AudioFormat.ENCODING_AAC_HE_V2 -> "HE-AAC v2"
    AudioFormat.ENCODING_AAC_ELD -> "AAC ELD"
    AudioFormat.ENCODING_AAC_XHE -> "xHE-AAC"
    AudioFormat.ENCODING_MP3 -> "MP3"
    AudioFormat.ENCODING_OPUS -> "OPUS"
    AudioFormat.ENCODING_AC3 -> "AC3"
    AudioFormat.ENCODING_E_AC3 -> "E-AC3"
    AudioFormat.ENCODING_DTS -> "DTS"
    AudioFormat.ENCODING_DTS_HD -> "DTS-HD"
    AudioFormat.ENCODING_DOLBY_TRUEHD -> "Dolby TrueHD"
    else -> "Encoding($encoding)"
  }

  private fun hasBluetoothConnectPermission(): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.BLUETOOTH_CONNECT,
      ) == PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  @SuppressLint("MissingPermission")
  private fun bindBluetoothA2dpProxy() {
    if (!hasBluetoothConnectPermission()) return
    val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val adapter = btManager?.adapter ?: return
    if (!adapter.isEnabled) return
    runCatching {
      adapter.getProfileProxy(appContext, bluetoothProfileListener, BluetoothProfile.A2DP)
    }
  }

  private fun unbindBluetoothA2dpProxy() {
    val proxy = bluetoothA2dpProxy ?: return
    val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    btManager?.adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy)
    bluetoothA2dpProxy = null
  }

  private fun clearCachedBluetoothInfo() {
    cachedBluetoothDeviceName = null
    cachedBluetoothCodecName = null
    cachedBluetoothBitrateKbps = null
    cachedBluetoothSampleRateHz = null
    cachedBluetoothBitDepth = null
    isBluetoothBitrateExact = false
  }

  @SuppressLint("MissingPermission", "PrivateApi")
  private fun updateBluetoothCodecInfo() {
    val proxy = bluetoothA2dpProxy
    if (proxy == null || !hasBluetoothConnectPermission()) {
      clearCachedBluetoothInfo()
      return
    }

    runCatching {
      val connectedDevice = proxy.connectedDevices.firstOrNull()
      if (connectedDevice == null) {
        clearCachedBluetoothInfo()
        return
      }

      cachedBluetoothDeviceName = runCatching { connectedDevice.name }
        .getOrNull()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val getCodecStatus = BluetoothA2dp::class.java.getMethod(
          "getCodecStatus",
          android.bluetooth.BluetoothDevice::class.java,
        )
        val status = getCodecStatus.invoke(proxy, connectedDevice) as? BluetoothCodecStatus
        val config: BluetoothCodecConfig? = status?.codecConfig
        if (config != null) {
          @Suppress("DEPRECATION")
          val codecName = mapBluetoothCodecType(config.codecType)
          cachedBluetoothCodecName = codecName
          cachedBluetoothSampleRateHz = mapBluetoothSampleRate(config.sampleRate)
          cachedBluetoothBitDepth = mapBluetoothBitDepth(config.bitsPerSample)
          val ldacBitrate = if (codecName == "LDAC") mapLdacBitrate(config.codecSpecific1) else null
          cachedBluetoothBitrateKbps = ldacBitrate ?: estimateBluetoothBitrateKbps(codecName)
          isBluetoothBitrateExact = ldacBitrate != null
          return
        }
      }
    }
  }

  private fun mapBluetoothCodecType(codecType: Int): String = when (codecType) {
    BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC -> "SBC"
    BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC -> "AAC"
    BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX -> "aptX"
    BluetoothCodecConfig.SOURCE_CODEC_TYPE_APTX_HD -> "aptX HD"
    BluetoothCodecConfig.SOURCE_CODEC_TYPE_LDAC -> "LDAC"
    else -> "Bluetooth Codec($codecType)"
  }

  private fun mapBluetoothSampleRate(sampleRateFlag: Int): Int? = when (sampleRateFlag) {
    BluetoothCodecConfig.SAMPLE_RATE_44100 -> 44_100
    BluetoothCodecConfig.SAMPLE_RATE_48000 -> 48_000
    BluetoothCodecConfig.SAMPLE_RATE_88200 -> 88_200
    BluetoothCodecConfig.SAMPLE_RATE_96000 -> 96_000
    BluetoothCodecConfig.SAMPLE_RATE_176400 -> 176_400
    BluetoothCodecConfig.SAMPLE_RATE_192000 -> 192_000
    else -> null
  }

  private fun mapBluetoothBitDepth(bitsFlag: Int): Int? = when (bitsFlag) {
    BluetoothCodecConfig.BITS_PER_SAMPLE_16 -> 16
    BluetoothCodecConfig.BITS_PER_SAMPLE_24 -> 24
    BluetoothCodecConfig.BITS_PER_SAMPLE_32 -> 32
    else -> null
  }

  private fun mapLdacBitrate(codecSpecific1: Long): Int? = when ((codecSpecific1 and 0xFFL).toInt()) {
    1000 -> 990
    1001 -> 660
    1002 -> 330
    else -> null
  }

  private fun estimateBluetoothBitrateKbps(codecName: String?): Int? = when (codecName) {
    "LDAC" -> 990
    "aptX HD" -> 576
    "aptX" -> 352
    "LC3" -> 256
    "AAC" -> 256
    "OPUS" -> 256
    "SBC" -> 328
    "MP3" -> 320
    else -> null
  }

  companion object {
    private const val ACTION_USB_PERMISSION = "com.audi.USB_PERMISSION"
  }
}
