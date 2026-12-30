/**
 * @file usb-audio-output.h
 * @brief Direct USB audio output context for bit-perfect playback (UAC 1.0 & UAC 2.0).
 *
 * Pipeline architecture:
 * - Pre-allocated ring buffer of up to 80 URB slots
 * - High-Speed (UAC 2.0, 8000 microframes/s): 8 packets/URB (1 ms), 80 active URBs (~80 ms)
 * - Full-Speed (UAC 1.0, 1000 frames/s): 4 packets/URB (4 ms), 20 active URBs (~80 ms)
 * - URBs complete in FIFO order (ISO_ASAP guarantees this)
 * - No malloc/free during streaming — avoids MTE pointer tag issues
 */

#pragma once

#include <atomic>
#include <cstdint>
#include <linux/usbdevice_fs.h>

#include "parametric-eq.h"

/**
 * Maximum number of isochronous packets per URB submission.
 * At USB high-speed (125us microframes), 8 packets = 1ms of audio.
 * Full-speed streams use 4 packets/URB (= 4ms of audio).
 */
#define USB_AUDIO_PACKETS_PER_URB 8

/**
 * Maximum number of URBs in the ring buffer.
 * 80 URBs ≈ 80 ms of in-flight audio at 8000 microframes/s (High-Speed).
 * Full-speed streams use 20 active URBs × 4 ms = 80 ms.
 */
#define USB_AUDIO_NUM_URBS 80

/**
 * Max bytes per URB data buffer.
 * Generously sized for both High-Speed (up to 768kHz 32-bit stereo) and
 * Full-Speed (up to 192kHz 32-bit stereo × 4 packets = 6144 bytes).
 */
#define USB_AUDIO_URB_BUFFER_SIZE 16384

/**
 * One slot in the pre-allocated URB ring buffer.
 * The URB struct and data buffer are allocated once at stream creation
 * and reused for the lifetime of the stream. This avoids all MTE
 * pointer tag issues since we never pass malloc'd pointers through
 * the kernel and back.
 */
struct UrbSlot {
    /**
     * The URB struct, heap-allocated with enough trailing space for
     * USB_AUDIO_PACKETS_PER_URB iso_frame_desc entries.
     */
    struct usbdevfs_urb *urb;

    /** Data buffer for PCM audio. Fixed size, pre-allocated. */
    uint8_t *buffer;

    /** Actual number of bytes written to buffer for current submission. */
    int dataLength;
};

/**
 * Aggregate state for one USB audio output stream.
 */
struct UsbAudioContext {
    int fd;
    int interfaceId;
    int endpointOut;
    int endpointFeedback;
    int32_t sampleRate;
    int32_t channelCount;
    int32_t bitDepth;
    int32_t bitResolution;
    int32_t bytesPerSample;
    int32_t bytesPerFrame;
    int32_t maxPacketSize;

    /** Effective USB ISO packet rate (8000.0 for High-Speed UAC2, 1000.0 for Full-Speed UAC1). */
    double packetsPerSecond;
    bool isHighSpeed;
    int packetsPerUrb;
    int numActiveUrbs;

    std::atomic<bool> running;
    std::atomic<float> volume{0.0f};
    float currentVolume = 0.0f;

    /** Scratch buffer for PCM format conversion (float -> int16/24/32). */
    uint8_t *transferBuffer;
    int32_t transferBufferCapacity;

    /** Pre-allocated scratch buffer for merging residual + new PCM in submitPcmToUrbs. */
    uint8_t *mergeScratchBuffer;
    int32_t mergeScratchCapacity;

    /** High-precision parametric EQ + soft limiter + TPDF dither engine. */
    ame::eq::ParametricEqEngine eqEngine;

    int64_t framesWritten;
    bool interfaceClaimed;

    // ── Ring buffer ─────────────────────────────────────────────
    /** Pre-allocated URB slots. Never freed during streaming. */
    UrbSlot ring[USB_AUDIO_NUM_URBS];

    /** Index of next slot to fill and submit (wraps modulo numActiveUrbs). */
    int submitIdx;

    /** Index of next slot to reap (wraps modulo numActiveUrbs). */
    int reapIdx;

    /** Number of URBs currently submitted and not yet reaped. */
    int urbsInFlight;

    /** Whether ring buffers have been allocated. */
    bool ringAllocated;

    /** Fractional accumulator for sample-rate-to-packet-size conversion. */
    double frameAccumulator;

    /**
     * Frames per ISO packet (microframe on HS, frame on FS), calibrated from
     * the DAC's async feedback endpoint when available.
     */
    double calibratedFpmf;

    /**
     * Residual buffer for bytes that didn't align to a complete URB
     * at the end of a write() call. Prepended to the next call's data
     * to avoid micro-discontinuities (pops) at buffer boundaries.
     */
    uint8_t residualBuffer[USB_AUDIO_URB_BUFFER_SIZE];
    int residualBytes;

    // ── Continuous feedback ─────────────────────────────────────
    /**
     * Dedicated URB for the async feedback endpoint.
     * Supports both 4-byte Q16.16 (High-Speed UAC 2.0) and 3-byte Q10.14 (Full-Speed UAC 1.0).
     */
    struct usbdevfs_urb *feedbackUrb;
    uint8_t feedbackBuffer[4];
    bool feedbackInFlight;
};

// ── Functions accessible from native-audio-engine ──────────────────

/**
 * Submit PCM data (already in the target bit depth) to the USB pipeline.
 * Blocks when the URB ring is full (natural backpressure from DAC clock).
 */
void submitPcmToUrbs(UsbAudioContext *ctx, const uint8_t *pcmData, int totalBytes);

/** 16-bit → 32-bit: shift left 16. */
void padInt16ToInt32(const uint8_t *src, uint8_t *dst, int numSamples);

/** 24-bit packed (3 bytes/sample) → 32-bit: sign-extend + shift left 8. */
void padInt24ToInt32(const uint8_t *src, uint8_t *dst, int numSamples);

/** int32 (24-bit sign-extended from libFLAC) → 32-bit: shift left 8. */
void shiftInt32From24(const uint8_t *src, uint8_t *dst, int numSamples);
