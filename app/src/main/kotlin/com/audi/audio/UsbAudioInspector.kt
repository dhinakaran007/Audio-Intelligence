package com.audi.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build

/**
 * Snapshot of hardware capabilities and live wire format read directly from a USB DAC
 * via [UsbManager] without claiming its interface or interrupting audio playback.
 */
data class UsbAudioDetails(
  val deviceName: String,
  val productName: String?,
  val protocolLabel: String,
  val hasPermission: Boolean,
  val supportedSampleRatesHz: List<Int> = emptyList(),
  val supportedBitDepths: List<Int> = emptyList(),
  val maxBitDepth: Int? = null,
  val maxChannels: Int? = null,
  val liveSampleRateHz: Int? = null,
  val activeBitDepth: Int? = null,
  val activeChannels: Int? = null,
  val isStreamingActive: Boolean? = null,
)

/**
 * Inspects attached USB Audio Class (UAC1/UAC2) DACs using read-only control transfers
 * and raw descriptor parsing. Never calls `claimInterface()`, so playback is untouched.
 */
class UsbAudioInspector(private val context: Context) {

  private val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager

  fun findUsbAudioDevice(preferredProductName: String? = null): UsbDevice? {
    val devices = usbManager?.deviceList?.values.orEmpty()
    val audioDevices = devices.filter(::hasAudioStreamingOutInterface)
    if (audioDevices.isEmpty()) return null

    if (!preferredProductName.isNullOrBlank()) {
      val normalizedTarget = preferredProductName
        .removePrefix("USB-Audio - ")
        .trim()
        .lowercase()
      val exact = audioDevices.firstOrNull { device ->
        val prod = device.productName?.trim()?.lowercase().orEmpty()
        prod.isNotEmpty() && (prod == normalizedTarget || normalizedTarget.contains(prod) || prod.contains(normalizedTarget))
      }
      if (exact != null) return exact
    }

    return audioDevices.first()
  }

  fun hasPermission(device: UsbDevice): Boolean =
    usbManager?.hasPermission(device) == true

  fun requestPermission(device: UsbDevice, action: String) {
    val manager = usbManager ?: return
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      PendingIntent.FLAG_MUTABLE
    } else {
      0
    }
    val intent = Intent(action).apply {
      setPackage(context.packageName)
    }
    val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
    runCatching { manager.requestPermission(device, pendingIntent) }
  }

  fun inspect(preferredProductName: String? = null): UsbAudioDetails? {
    val manager = usbManager ?: return null
    val device = findUsbAudioDevice(preferredProductName) ?: return null
    val protocolLabel = detectProtocolLabel(device)
    val productName = runCatching { device.productName?.trim()?.takeIf { it.isNotEmpty() } }
      .getOrNull()

    if (!manager.hasPermission(device)) {
      return UsbAudioDetails(
        deviceName = device.deviceName,
        productName = productName,
        protocolLabel = protocolLabel,
        hasPermission = false,
      )
    }

    val connection = runCatching { manager.openDevice(device) }.getOrNull()
      ?: return UsbAudioDetails(
        deviceName = device.deviceName,
        productName = productName,
        protocolLabel = protocolLabel,
        hasPermission = true,
      )

    return try {
      val raw = connection.rawDescriptors
      if (raw == null || raw.isEmpty()) {
        UsbAudioDetails(
          deviceName = device.deviceName,
          productName = productName,
          protocolLabel = protocolLabel,
          hasPermission = true,
        )
      } else {
        inspectWithDescriptors(device, productName, protocolLabel, connection, raw)
      }
    } finally {
      runCatching { connection.close() }
    }
  }

  private fun inspectWithDescriptors(
    device: UsbDevice,
    productName: String?,
    fallbackProtocol: String,
    connection: UsbDeviceConnection,
    raw: ByteArray,
  ): UsbAudioDetails {
    val parsed = UsbAudioDescriptorParser.parse(raw)
    val protocolLabel = if (parsed.isUac2) "UAC 2.0" else fallbackProtocol

    val supportedRates = mutableListOf<Int>()
    supportedRates += parsed.staticSampleRatesHz

    var liveSampleRateHz: Int? = null
    var activeAltSetting: UsbAudioDescriptorParser.StreamingAltSetting? = null
    var isStreamingActive: Boolean? = null

    // Query active alternate setting (GET_INTERFACE) on OUT streaming interface to know
    // whether audio is currently flowing and the exact wire bit depth/channels.
    val outInterfaceNum = parsed.outInterfaceNumbers.firstOrNull()
    if (outInterfaceNum != null) {
      val altBuf = ByteArray(1)
      val altResult = runCatching {
        connection.controlTransfer(
          REQ_TYPE_STD_IN_INTERFACE,
          REQ_GET_INTERFACE,
          0,
          outInterfaceNum,
          altBuf,
          altBuf.size,
          CONTROL_TIMEOUT_MS,
        )
      }.getOrDefault(-1)
      if (altResult == 1) {
        val activeAltNum = altBuf[0].toInt() and 0xFF
        isStreamingActive = activeAltNum > 0
        if (activeAltNum > 0) {
          activeAltSetting = parsed.outAltSettings.firstOrNull {
            it.interfaceNumber == outInterfaceNum && it.alternateSetting == activeAltNum
          }
        }
      }
    }

    if (parsed.isUac2) {
      val acIntf = parsed.audioControlInterfaceNumber ?: 0
      for (clockId in parsed.uac2ClockSourceIds) {
        val wIndex = (clockId shl 8) or (acIntf and 0xFF)
        if (supportedRates.isEmpty()) {
          val rangeBuf = ByteArray(256)
          val rangeLen = runCatching {
            connection.controlTransfer(
              REQ_TYPE_CLASS_IN_INTERFACE,
              UAC2_REQ_RANGE,
              UAC2_CS_SAM_FREQ_CONTROL shl 8,
              wIndex,
              rangeBuf,
              rangeBuf.size,
              CONTROL_TIMEOUT_MS,
            )
          }.getOrDefault(-1)
          if (rangeLen >= 2) {
            supportedRates += UsbAudioDescriptorParser.parseUac2SampleRateRange(rangeBuf, rangeLen)
          }
        }

        if (liveSampleRateHz == null) {
          val curBuf = ByteArray(4)
          val curLen = runCatching {
            connection.controlTransfer(
              REQ_TYPE_CLASS_IN_INTERFACE,
              UAC2_REQ_CUR,
              UAC2_CS_SAM_FREQ_CONTROL shl 8,
              wIndex,
              curBuf,
              curBuf.size,
              CONTROL_TIMEOUT_MS,
            )
          }.getOrDefault(-1)
          if (curLen >= 4) {
            liveSampleRateHz = UsbAudioDescriptorParser.parseUac2CurrentSampleRate(curBuf, curLen)
          }
        }
      }
    } else {
      // UAC1: query live sample rate from the active (or first) OUT isochronous endpoint
      val epAddr = activeAltSetting?.outEndpointAddress
        ?: parsed.outAltSettings.firstOrNull()?.outEndpointAddress
      if (epAddr != null) {
        val curBuf = ByteArray(3)
        val curLen = runCatching {
          connection.controlTransfer(
            REQ_TYPE_CLASS_IN_ENDPOINT,
            UAC1_REQ_GET_CUR,
            UAC1_CS_SAM_FREQ_CONTROL shl 8,
            epAddr,
            curBuf,
            curBuf.size,
            CONTROL_TIMEOUT_MS,
          )
        }.getOrDefault(-1)
        if (curLen >= 3) {
          liveSampleRateHz = UsbAudioDescriptorParser.parseUac1CurrentSampleRate(curBuf, curLen)
        }
      }
    }

    return UsbAudioDetails(
      deviceName = device.deviceName,
      productName = productName,
      protocolLabel = protocolLabel,
      hasPermission = true,
      supportedSampleRatesHz = supportedRates.distinct().sorted(),
      supportedBitDepths = parsed.supportedBitDepths,
      maxBitDepth = parsed.maxBitDepth,
      maxChannels = parsed.maxChannels,
      liveSampleRateHz = liveSampleRateHz,
      activeBitDepth = activeAltSetting?.effectiveBitDepth,
      activeChannels = activeAltSetting?.channels,
      isStreamingActive = isStreamingActive,
    )
  }

  private fun hasAudioStreamingOutInterface(device: UsbDevice): Boolean {
    for (i in 0 until device.interfaceCount) {
      val intf = device.getInterface(i)
      if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO || intf.interfaceSubclass != 2) {
        continue
      }
      for (e in 0 until intf.endpointCount) {
        val ep = intf.getEndpoint(e)
        if (ep.direction == UsbConstants.USB_DIR_OUT && ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) {
          return true
        }
      }
    }
    return false
  }

  private fun detectProtocolLabel(device: UsbDevice): String {
    for (i in 0 until device.interfaceCount) {
      val intf = device.getInterface(i)
      if (intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO && intf.interfaceSubclass == 1) {
        return when (intf.interfaceProtocol) {
          0x20 -> "UAC 2.0"
          0x30 -> "UAC 3.0"
          else -> "UAC 1.0"
        }
      }
    }
    return "USB Audio"
  }

  companion object {
    private const val CONTROL_TIMEOUT_MS = 250

    private const val REQ_TYPE_STD_IN_INTERFACE = 0x81
    private const val REQ_GET_INTERFACE = 0x0A

    private const val REQ_TYPE_CLASS_IN_INTERFACE = 0xA1
    private const val UAC2_REQ_CUR = 0x01
    private const val UAC2_REQ_RANGE = 0x02
    private const val UAC2_CS_SAM_FREQ_CONTROL = 0x01

    private const val REQ_TYPE_CLASS_IN_ENDPOINT = 0xA2
    private const val UAC1_REQ_GET_CUR = 0x81
    private const val UAC1_CS_SAM_FREQ_CONTROL = 0x01
  }
}
