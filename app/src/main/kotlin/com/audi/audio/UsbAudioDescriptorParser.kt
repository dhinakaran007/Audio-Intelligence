package com.audi.audio

/**
 * Pure parser for USB Audio Class 1.0 (UAC1) and 2.0 (UAC2) raw descriptors and
 * sample-rate control transfer payloads (`GET_RANGE` / `GET_CUR`).
 */
object UsbAudioDescriptorParser {

  private const val DT_INTERFACE = 0x04
  private const val DT_ENDPOINT = 0x05
  private const val DT_CS_INTERFACE = 0x24

  private const val USB_CLASS_AUDIO = 0x01
  private const val USB_SUBCLASS_AUDIOCONTROL = 0x01
  private const val USB_SUBCLASS_AUDIOSTREAMING = 0x02
  private const val UAC_PROTOCOL_V2 = 0x20

  // AudioControl CS_INTERFACE subtypes
  private const val AC_INPUT_TERMINAL = 0x02
  private const val AC_CLOCK_SOURCE = 0x0A
  private const val AC_CLOCK_SELECTOR = 0x0B

  // AudioStreaming CS_INTERFACE subtypes
  private const val AS_GENERAL = 0x01
  private const val AS_FORMAT_TYPE = 0x02

  // USB Terminal Type for streaming data from host to device (playback OUT)
  private const val TERMINAL_TYPE_USB_STREAMING = 0x0101

  private const val FORMAT_TYPE_I = 0x01
  private const val EP_TRANSFER_TYPE_ISOCH = 0x01
  private const val EP_DIR_IN = 0x80

  private const val MIN_VALID_SAMPLE_RATE_HZ = 8_000
  private const val MAX_VALID_SAMPLE_RATE_HZ = 1_536_000

  private val STANDARD_SAMPLE_RATES_HZ = intArrayOf(
    8_000,
    11_025,
    12_000,
    16_000,
    22_050,
    24_000,
    32_000,
    44_100,
    48_000,
    88_200,
    96_000,
    176_400,
    192_000,
    352_800,
    384_000,
    705_600,
    768_000,
  )

  data class StreamingAltSetting(
    val interfaceNumber: Int,
    val alternateSetting: Int,
    val isUac2: Boolean,
    val terminalLink: Int?,
    val channels: Int?,
    val subslotSizeBytes: Int?,
    val bitResolution: Int?,
    val outEndpointAddress: Int?,
    val sampleRatesHz: List<Int>,
  ) {
    val effectiveBitDepth: Int?
      get() = bitResolution?.takeIf { it > 0 }
        ?: subslotSizeBytes?.takeIf { it in 1..4 }?.let { it * 8 }
  }

  data class ParsedUsbAudio(
    val audioControlInterfaceNumber: Int?,
    val isUac2: Boolean,
    val uac2ClockSourceIds: List<Int>,
    val outAltSettings: List<StreamingAltSetting>,
  ) {
    val outInterfaceNumbers: List<Int>
      get() = outAltSettings.map { it.interfaceNumber }.distinct()

    val supportedBitDepths: List<Int>
      get() = outAltSettings.mapNotNull { it.effectiveBitDepth }.distinct().sorted()

    val maxBitDepth: Int?
      get() = supportedBitDepths.maxOrNull()

    val maxChannels: Int?
      get() = outAltSettings.mapNotNull { it.channels }.maxOrNull()

    val staticSampleRatesHz: List<Int>
      get() = outAltSettings.flatMap { it.sampleRatesHz }.distinct().sorted()
  }

  fun parse(rawDescriptors: ByteArray): ParsedUsbAudio {
    var acInterfaceNumber: Int? = null
    var acIsUac2 = false

    val clockSourceIds = mutableListOf<Int>()
    val clockSelectors = mutableMapOf<Int, List<Int>>()
    val streamingInputTerminalClocks = mutableMapOf<Int, Int>()

    var currentClass = -1
    var currentSubclass = -1
    var currentProtocol = -1
    var currentInterfaceNumber = -1
    var currentAltSetting = -1

    data class MutableAlt(
      val interfaceNumber: Int,
      val alternateSetting: Int,
      val isUac2: Boolean,
      var terminalLink: Int? = null,
      var channels: Int? = null,
      var subslotSizeBytes: Int? = null,
      var bitResolution: Int? = null,
      var outEndpointAddress: Int? = null,
      val sampleRatesHz: MutableList<Int> = mutableListOf(),
    )

    val allStreamingAlts = mutableListOf<MutableAlt>()
    var currentAlt: MutableAlt? = null

    var offset = 0
    while (offset + 2 <= rawDescriptors.size) {
      val len = rawDescriptors[offset].toInt() and 0xFF
      if (len < 2 || offset + len > rawDescriptors.size) break
      val type = rawDescriptors[offset + 1].toInt() and 0xFF

      when (type) {
        DT_INTERFACE -> {
          if (len >= 9) {
            currentInterfaceNumber = rawDescriptors[offset + 2].toInt() and 0xFF
            currentAltSetting = rawDescriptors[offset + 3].toInt() and 0xFF
            currentClass = rawDescriptors[offset + 5].toInt() and 0xFF
            currentSubclass = rawDescriptors[offset + 6].toInt() and 0xFF
            currentProtocol = rawDescriptors[offset + 7].toInt() and 0xFF

            if (currentClass == USB_CLASS_AUDIO && currentSubclass == USB_SUBCLASS_AUDIOCONTROL) {
              if (acInterfaceNumber == null) {
                acInterfaceNumber = currentInterfaceNumber
                acIsUac2 = currentProtocol == UAC_PROTOCOL_V2
              }
              currentAlt = null
            } else if (
              currentClass == USB_CLASS_AUDIO &&
              currentSubclass == USB_SUBCLASS_AUDIOSTREAMING
            ) {
              val alt = MutableAlt(
                interfaceNumber = currentInterfaceNumber,
                alternateSetting = currentAltSetting,
                isUac2 = currentProtocol == UAC_PROTOCOL_V2,
              )
              allStreamingAlts += alt
              currentAlt = alt
            } else {
              currentAlt = null
            }
          }
        }

        DT_CS_INTERFACE -> {
          if (len >= 3) {
            val subtype = rawDescriptors[offset + 2].toInt() and 0xFF
            if (currentClass == USB_CLASS_AUDIO && currentSubclass == USB_SUBCLASS_AUDIOCONTROL) {
              if (currentProtocol == UAC_PROTOCOL_V2) {
                when (subtype) {
                  AC_CLOCK_SOURCE -> {
                    if (len >= 6) {
                      val clockId = rawDescriptors[offset + 3].toInt() and 0xFF
                      val bmControls = rawDescriptors[offset + 5].toInt() and 0xFF
                      val freqReadable = (bmControls and 0x03) != 0
                      if (freqReadable || clockId !in clockSourceIds) {
                        clockSourceIds += clockId
                      }
                    }
                  }

                  AC_CLOCK_SELECTOR -> {
                    if (len >= 5) {
                      val selectorId = rawDescriptors[offset + 3].toInt() and 0xFF
                      val pinCount = rawDescriptors[offset + 4].toInt() and 0xFF
                      val sources = mutableListOf<Int>()
                      for (i in 0 until pinCount) {
                        if (offset + 5 + i < offset + len) {
                          sources += rawDescriptors[offset + 5 + i].toInt() and 0xFF
                        }
                      }
                      clockSelectors[selectorId] = sources
                    }
                  }

                  AC_INPUT_TERMINAL -> {
                    if (len >= 8) {
                      val terminalId = rawDescriptors[offset + 3].toInt() and 0xFF
                      val terminalType = u16Le(rawDescriptors, offset + 4)
                      val cSourceId = rawDescriptors[offset + 7].toInt() and 0xFF
                      if (terminalType == TERMINAL_TYPE_USB_STREAMING) {
                        streamingInputTerminalClocks[terminalId] = cSourceId
                      }
                    }
                  }
                }
              }
            } else if (
              currentClass == USB_CLASS_AUDIO &&
              currentSubclass == USB_SUBCLASS_AUDIOSTREAMING &&
              currentAlt != null
            ) {
              val alt = currentAlt
              when (subtype) {
                AS_GENERAL -> {
                  if (alt.isUac2 && len >= 11) {
                    alt.terminalLink = rawDescriptors[offset + 3].toInt() and 0xFF
                    val nrChannels = rawDescriptors[offset + 10].toInt() and 0xFF
                    if (nrChannels > 0) alt.channels = nrChannels
                  } else if (!alt.isUac2 && len >= 4) {
                    alt.terminalLink = rawDescriptors[offset + 3].toInt() and 0xFF
                  }
                }

                AS_FORMAT_TYPE -> {
                  if (alt.isUac2 && len >= 6) {
                    val formatType = rawDescriptors[offset + 3].toInt() and 0xFF
                    if (formatType == FORMAT_TYPE_I) {
                      alt.subslotSizeBytes = rawDescriptors[offset + 4].toInt() and 0xFF
                      alt.bitResolution = rawDescriptors[offset + 5].toInt() and 0xFF
                    }
                  } else if (!alt.isUac2 && len >= 8) {
                    val formatType = rawDescriptors[offset + 3].toInt() and 0xFF
                    if (formatType == FORMAT_TYPE_I) {
                      val nrChannels = rawDescriptors[offset + 4].toInt() and 0xFF
                      if (nrChannels > 0) alt.channels = nrChannels
                      alt.subslotSizeBytes = rawDescriptors[offset + 5].toInt() and 0xFF
                      alt.bitResolution = rawDescriptors[offset + 6].toInt() and 0xFF
                      val samFreqType = rawDescriptors[offset + 7].toInt() and 0xFF
                      if (samFreqType == 0 && len >= 14) {
                        val minHz = u24Le(rawDescriptors, offset + 8)
                        val maxHz = u24Le(rawDescriptors, offset + 11)
                        alt.sampleRatesHz += expandRange(minHz, maxHz, stepHz = 0)
                      } else if (samFreqType > 0) {
                        for (i in 0 until samFreqType) {
                          val rateOffset = offset + 8 + (i * 3)
                          if (rateOffset + 3 <= offset + len) {
                            val hz = u24Le(rawDescriptors, rateOffset)
                            if (hz in MIN_VALID_SAMPLE_RATE_HZ..MAX_VALID_SAMPLE_RATE_HZ) {
                              alt.sampleRatesHz += hz
                            }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }

        DT_ENDPOINT -> {
          val alt = currentAlt
          if (alt != null && len >= 4) {
            val epAddr = rawDescriptors[offset + 2].toInt() and 0xFF
            val bmAttributes = rawDescriptors[offset + 3].toInt() and 0xFF
            val isOut = (epAddr and EP_DIR_IN) == 0
            val isIsoch = (bmAttributes and 0x03) == EP_TRANSFER_TYPE_ISOCH
            if (isOut && isIsoch) {
              alt.outEndpointAddress = epAddr
            }
          }
        }
      }

      offset += len
    }

    val outAlts = allStreamingAlts
      .filter { it.alternateSetting > 0 && it.outEndpointAddress != null }
      .map {
        StreamingAltSetting(
          interfaceNumber = it.interfaceNumber,
          alternateSetting = it.alternateSetting,
          isUac2 = it.isUac2,
          terminalLink = it.terminalLink,
          channels = it.channels,
          subslotSizeBytes = it.subslotSizeBytes,
          bitResolution = it.bitResolution,
          outEndpointAddress = it.outEndpointAddress,
          sampleRatesHz = it.sampleRatesHz.distinct().sorted(),
        )
      }

    // Prioritize clock IDs linked to the playback streaming INPUT_TERMINAL (USB Streaming OUT)
    val preferredClockIds = mutableListOf<Int>()
    for (alt in outAlts) {
      val termLink = alt.terminalLink ?: continue
      val sourceId = streamingInputTerminalClocks[termLink] ?: continue
      val selectorSources = clockSelectors[sourceId]
      if (selectorSources != null) {
        preferredClockIds += selectorSources
      } else {
        preferredClockIds += sourceId
      }
    }
    val orderedClockIds = (preferredClockIds + clockSourceIds).distinct()

    return ParsedUsbAudio(
      audioControlInterfaceNumber = acInterfaceNumber,
      isUac2 = acIsUac2 || outAlts.any { it.isUac2 },
      uac2ClockSourceIds = orderedClockIds,
      outAltSettings = outAlts,
    )
  }

  /**
   * Parses a UAC2 `GET_RANGE` payload for `CS_SAM_FREQ_CONTROL`.
   * Layout: uint16 `wNumSubRanges`, followed by `wNumSubRanges` x 12-byte (`dMIN`, `dMAX`, `dRES`).
   */
  fun parseUac2SampleRateRange(data: ByteArray, length: Int = data.size): List<Int> {
    if (length < 2 || data.size < length) return emptyList()
    val numSubRanges = u16Le(data, 0)
    if (numSubRanges <= 0) return emptyList()

    val rates = mutableListOf<Int>()
    for (i in 0 until numSubRanges) {
      val base = 2 + (i * 12)
      if (base + 12 > length) break
      val minHz = u32Le(data, base)
      val maxHz = u32Le(data, base + 4)
      val resHz = u32Le(data, base + 8)
      if (minHz <= 0 || maxHz < minHz) continue
      if (minHz == maxHz) {
        if (minHz in MIN_VALID_SAMPLE_RATE_HZ..MAX_VALID_SAMPLE_RATE_HZ) {
          rates += minHz.toInt()
        }
      } else {
        rates += expandRange(
          minHz = minHz.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
          maxHz = maxHz.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
          stepHz = resHz.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        )
      }
    }
    return rates.distinct().sorted()
  }

  /** Parses a UAC2 `GET_CUR` payload (4-byte uint32 LE sample rate in Hz). */
  fun parseUac2CurrentSampleRate(data: ByteArray, length: Int = data.size): Int? {
    if (length < 4 || data.size < 4) return null
    val hz = u32Le(data, 0)
    return hz.takeIf { it in MIN_VALID_SAMPLE_RATE_HZ..MAX_VALID_SAMPLE_RATE_HZ }?.toInt()
  }

  /** Parses a UAC1 `GET_CUR` payload (3-byte uint24 LE sample rate in Hz). */
  fun parseUac1CurrentSampleRate(data: ByteArray, length: Int = data.size): Int? {
    if (length < 3 || data.size < 3) return null
    val hz = u24Le(data, 0)
    return hz.takeIf { it in MIN_VALID_SAMPLE_RATE_HZ..MAX_VALID_SAMPLE_RATE_HZ }
  }

  private fun expandRange(minHz: Int, maxHz: Int, stepHz: Int): List<Int> {
    if (maxHz < minHz || minHz <= 0) return emptyList()
    return STANDARD_SAMPLE_RATES_HZ.filter { rate ->
      rate in minHz..maxHz &&
        rate in MIN_VALID_SAMPLE_RATE_HZ..MAX_VALID_SAMPLE_RATE_HZ &&
        (stepHz <= 0 || (rate - minHz) % stepHz == 0)
    }
  }

  private fun u16Le(data: ByteArray, offset: Int): Int {
    return (data[offset].toInt() and 0xFF) or
      ((data[offset + 1].toInt() and 0xFF) shl 8)
  }

  private fun u24Le(data: ByteArray, offset: Int): Int {
    return (data[offset].toInt() and 0xFF) or
      ((data[offset + 1].toInt() and 0xFF) shl 8) or
      ((data[offset + 2].toInt() and 0xFF) shl 16)
  }

  private fun u32Le(data: ByteArray, offset: Int): Long {
    return (data[offset].toLong() and 0xFFL) or
      ((data[offset + 1].toLong() and 0xFFL) shl 8) or
      ((data[offset + 2].toLong() and 0xFFL) shl 16) or
      ((data[offset + 3].toLong() and 0xFFL) shl 24)
  }
}
