package com.audi.audio

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothCodecConfig
import android.bluetooth.BluetoothCodecStatus
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors connected audio output devices, active playback routing, and Bluetooth A2DP codec
 * details via [AudioManager] and [BluetoothA2dp].
 */
class AudioDeviceMonitor(context: Context) {

  private val appContext = context.applicationContext
  private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private val mainHandler = Handler(Looper.getMainLooper())

  private val _outputDevices = MutableStateFlow<List<OutputDeviceInfo>>(emptyList())
  val outputDevices: StateFlow<List<OutputDeviceInfo>> = _outputDevices.asStateFlow()

  private val _activeOutputDevice = MutableStateFlow<OutputDeviceInfo?>(null)
  val activeOutputDevice: StateFlow<OutputDeviceInfo?> = _activeOutputDevice.asStateFlow()

  private val _isPlaybackActive = MutableStateFlow(false)
  val isPlaybackActive: StateFlow<Boolean> = _isPlaybackActive.asStateFlow()

  private val _hasBluetoothPermission = MutableStateFlow(false)
  val hasBluetoothPermission: StateFlow<Boolean> = _hasBluetoothPermission.asStateFlow()

  private var routedDeviceId: Int? = null
  private var bluetoothA2dpProxy: BluetoothA2dp? = null
  private var cachedBluetoothCodecName: String? = null
  private var cachedBluetoothBitrateKbps: Int? = null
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
        cachedBluetoothCodecName = null
        cachedBluetoothBitrateKbps = null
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
    unbindBluetoothA2dpProxy()
  }

  fun refresh() {
    val btGranted = hasBluetoothConnectPermission()
    _hasBluetoothPermission.value = btGranted
    if (btGranted && bluetoothA2dpProxy == null && isStarted) {
      bindBluetoothA2dpProxy()
    }
    updateBluetoothCodecInfo()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      updateFromPlaybackConfigs(audioManager.activePlaybackConfigurations)
    } else {
      _isPlaybackActive.value = audioManager.isMusicActive
      refreshDevicesSnapshot()
    }
  }

  private fun updateFromPlaybackConfigs(configs: List<AudioPlaybackConfiguration>) {
    val activeConfigs = configs
    _isPlaybackActive.value = activeConfigs.isNotEmpty() || audioManager.isMusicActive

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      routedDeviceId = activeConfigs
        .asSequence()
        .mapNotNull { runCatching { it.audioDeviceInfo }.getOrNull() }
        .firstOrNull()
        ?.id
    }
    refreshDevicesSnapshot()
  }

  private fun refreshDevicesSnapshot() {
    val rawDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    val filteredDevices = rawDevices.filter { isUserRelevantOutput(it.type) }
    val candidates = filteredDevices.ifEmpty { rawDevices }

    val preferredActiveId = routedDeviceId ?: selectPrimaryDeviceId(candidates)
    val mapped = candidates.map { device ->
      mapDevice(device, isActive = device.id == preferredActiveId)
    }

    _outputDevices.value = mapped
    _activeOutputDevice.value = mapped.firstOrNull { it.isActive } ?: mapped.firstOrNull()
  }

  private fun selectPrimaryDeviceId(devices: List<AudioDeviceInfo>): Int? {
    val priorityOrder = listOf(
      OutputDeviceType.BLUETOOTH,
      OutputDeviceType.USB_AUDIO,
      OutputDeviceType.WIRED_HEADPHONES,
      OutputDeviceType.SPEAKER,
      OutputDeviceType.OTHER,
    )
    for (type in priorityOrder) {
      val match = devices.firstOrNull { mapDeviceType(it.type) == type }
      if (match != null) return match.id
    }
    return devices.firstOrNull()?.id
  }

  private fun mapDevice(device: AudioDeviceInfo, isActive: Boolean): OutputDeviceInfo {
    val deviceType = mapDeviceType(device.type)
    val name = device.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
      ?: deviceType.label
    val sampleRates = device.sampleRates.sorted()
    val channelCounts = device.channelCounts.sorted()
    val encodingLabels = device.encodings.map(::mapEncodingName).distinct()
    val bitDepth = inferBitDepth(device.encodings)
    val maxSampleRate = sampleRates.maxOrNull()
    val channels = channelCounts.maxOrNull()?.coerceAtMost(2) ?: 2

    val btCodec = if (deviceType == OutputDeviceType.BLUETOOTH) cachedBluetoothCodecName else null
    val streamingBitrate = when {
      deviceType == OutputDeviceType.BLUETOOTH && cachedBluetoothBitrateKbps != null ->
        cachedBluetoothBitrateKbps
      deviceType == OutputDeviceType.BLUETOOTH ->
        estimateBluetoothBitrateKbps(btCodec)
      else ->
        AudioQualityCalculator.estimatePcmBitrateKbps(
          sampleRateHz = maxSampleRate ?: 48_000,
          bitDepth = bitDepth,
          channelCount = channels,
        )
    }

    return OutputDeviceInfo(
      id = device.id,
      name = name,
      type = deviceType,
      isActive = isActive,
      sampleRatesHz = sampleRates,
      channelCounts = channelCounts,
      encodings = encodingLabels,
      maxSampleRateHz = maxSampleRate,
      bitDepth = bitDepth,
      streamingBitrateKbps = streamingBitrate,
      bluetoothCodec = btCodec,
    )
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

  private fun inferBitDepth(encodings: IntArray): Int = when {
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

  @SuppressLint("MissingPermission", "PrivateApi")
  private fun updateBluetoothCodecInfo() {
    val proxy = bluetoothA2dpProxy
    if (proxy == null || !hasBluetoothConnectPermission()) {
      cachedBluetoothCodecName = null
      cachedBluetoothBitrateKbps = null
      return
    }

    runCatching {
      val connectedDevice = proxy.connectedDevices.firstOrNull()
      if (connectedDevice == null) {
        cachedBluetoothCodecName = null
        cachedBluetoothBitrateKbps = null
        return
      }

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val getCodecStatus = BluetoothA2dp::class.java.getMethod(
          "getCodecStatus",
          android.bluetooth.BluetoothDevice::class.java,
        )
        val status = getCodecStatus.invoke(proxy, connectedDevice) as? BluetoothCodecStatus
        val config: BluetoothCodecConfig? = status?.codecConfig
        if (config != null) {
          val codecName = mapBluetoothCodecType(config.codecType)
          cachedBluetoothCodecName = codecName
          cachedBluetoothBitrateKbps = estimateBluetoothBitrateKbps(codecName)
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

  private fun estimateBluetoothBitrateKbps(codecName: String?): Int? = when (codecName) {
    "LDAC" -> 990
    "aptX HD" -> 576
    "aptX" -> 352
    "AAC" -> 256
    "SBC" -> 328
    else -> null
  }
}
