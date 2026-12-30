/**
 * @file usb-audio-output.cpp
 * @brief Direct USB audio output via Linux usbdevfs isochronous transfers (UAC 1.0 & UAC 2.0).
 *
 * Pipeline: pre-allocated ring buffer of up to USB_AUDIO_NUM_URBS (= 80) URBs.
 * - High-Speed (UAC 2.0, 8000 microframes/s): 8 packets/URB (1 ms), 80 URBs (~80 ms)
 * - Full-Speed (UAC 1.0, 1000 frames/s): 4 packets/URB (4 ms), 20 URBs (~80 ms)
 * No malloc/free during streaming — completely avoids ARM MTE pointer tag issues.
 */

#include "usb-audio-output.h"

#include <jni.h>
#include <android/log.h>
#include <cerrno>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <new>
#include <unistd.h>
#include <poll.h>
#include <time.h>
#include <sys/ioctl.h>
#include <linux/usbdevice_fs.h>

#ifndef USBDEVFS_URB_ISO_ASAP
#define USBDEVFS_URB_ISO_ASAP 0x02
#endif

#define TAG "UsbAudioOutput"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

// ── Float → PCM conversion ──────────────────────────────────────────

static inline float clampf(float v) { return v > 1.0f ? 1.0f : (v < -1.0f ? -1.0f : v); }

static void convertFloatToInt16Ramped(
        const float *src, uint8_t *dst, int totalFrames, int channels,
        float &curVol, float targetVol, float alpha) {
    auto *out = reinterpret_cast<int16_t *>(dst);
    int idx = 0;
    for (int f = 0; f < totalFrames; f++) {
        curVol += (targetVol - curVol) * alpha;
        if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
        for (int c = 0; c < channels; c++, idx++) {
            float s = clampf(src[idx] * curVol) * 32768.0f;
            if (s > 32767.0f) s = 32767.0f;
            if (s < -32768.0f) s = -32768.0f;
            out[idx] = (int16_t)s;
        }
    }
}

static void convertFloatToInt24Ramped(
        const float *src, uint8_t *dst, int totalFrames, int channels,
        float &curVol, float targetVol, float alpha) {
    int idx = 0;
    for (int f = 0; f < totalFrames; f++) {
        curVol += (targetVol - curVol) * alpha;
        if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
        for (int c = 0; c < channels; c++, idx++) {
            float s = clampf(src[idx] * curVol) * 8388608.0f;
            if (s > 8388607.0f) s = 8388607.0f;
            if (s < -8388608.0f) s = -8388608.0f;
            int32_t v = (int32_t)s;
            dst[idx * 3] = v & 0xFF;
            dst[idx * 3 + 1] = (v >> 8) & 0xFF;
            dst[idx * 3 + 2] = (v >> 16) & 0xFF;
        }
    }
}

static void convertFloatToInt32Ramped(
        const float *src, uint8_t *dst, int totalFrames, int channels,
        float &curVol, float targetVol, float alpha) {
    auto *out = reinterpret_cast<int32_t *>(dst);
    int idx = 0;
    for (int f = 0; f < totalFrames; f++) {
        curVol += (targetVol - curVol) * alpha;
        if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
        for (int c = 0; c < channels; c++, idx++) {
            double s = (double)clampf(src[idx] * curVol) * 2147483648.0;
            if (s > 2147483647.0) s = 2147483647.0;
            if (s < -2147483648.0) s = -2147483648.0;
            out[idx] = (int32_t)s;
        }
    }
}

// ── Ring buffer management ──────────────────────────────────────────

static bool allocRing(UsbAudioContext *ctx) {
    size_t urbStructSize = sizeof(struct usbdevfs_urb) +
                           USB_AUDIO_PACKETS_PER_URB * sizeof(struct usbdevfs_iso_packet_desc);
    for (int i = 0; i < USB_AUDIO_NUM_URBS; i++) {
        ctx->ring[i].urb = (struct usbdevfs_urb *)calloc(1, urbStructSize);
        ctx->ring[i].buffer = (uint8_t *)malloc(USB_AUDIO_URB_BUFFER_SIZE);
        ctx->ring[i].dataLength = 0;
        if (!ctx->ring[i].urb || !ctx->ring[i].buffer) {
            LOGE("allocRing: OOM at slot %d", i);
            for (int j = 0; j <= i; j++) {
                free(ctx->ring[j].urb);
                free(ctx->ring[j].buffer);
            }
            return false;
        }
    }
    ctx->ringAllocated = true;
    return true;
}

static void freeRing(UsbAudioContext *ctx) {
    if (!ctx->ringAllocated) return;
    for (int i = 0; i < USB_AUDIO_NUM_URBS; i++) {
        free(ctx->ring[i].urb);
        free(ctx->ring[i].buffer);
        ctx->ring[i].urb = nullptr;
        ctx->ring[i].buffer = nullptr;
    }
    ctx->ringAllocated = false;
}

// ── USB feedback helpers (Q16.16 4-byte HS & Q10.14 3-byte FS) ──────

static double parseFeedbackBytes(const uint8_t *fb, unsigned int actualLen, bool isHighSpeed) {
    if (actualLen >= 4) {
        uint32_t raw = (uint32_t)fb[0] | ((uint32_t)fb[1] << 8) |
                       ((uint32_t)fb[2] << 16) | ((uint32_t)fb[3] << 24);
        return raw / 65536.0;
    }
    if (actualLen == 3) {
        uint32_t raw = (uint32_t)fb[0] | ((uint32_t)fb[1] << 8) | ((uint32_t)fb[2] << 16);
        // UAC 1.0 Full-Speed feedback is 10.14 fixed-point frames per 1ms frame
        return isHighSpeed ? (raw / 65536.0) : (raw / 16384.0);
    }
    return 0.0;
}

static double readFeedback(int fd, int ep, bool isHighSpeed) {
    uint8_t fb[4] = {};
    int fbLen = isHighSpeed ? 4 : 3;
    size_t sz = sizeof(struct usbdevfs_urb) + sizeof(struct usbdevfs_iso_packet_desc);
    auto *u = (struct usbdevfs_urb *)calloc(1, sz);
    if (!u) return 0;
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->endpoint = (unsigned char)ep;
    u->buffer = fb;
    u->buffer_length = fbLen;
    u->number_of_packets = 1;
    u->iso_frame_desc[0].length = (unsigned)fbLen;
    if (ioctl(fd, USBDEVFS_SUBMITURB, u) < 0) { free(u); return 0; }
    struct usbdevfs_urb *c = nullptr;
    usleep(isHighSpeed ? 2000 : 5000);
    if (ioctl(fd, USBDEVFS_REAPURBNDELAY, &c) < 0) {
        ioctl(fd, USBDEVFS_DISCARDURB, u);
        ioctl(fd, USBDEVFS_REAPURBNDELAY, &c);
        free(u); return 0;
    }
    double r = parseFeedbackBytes(fb, u->iso_frame_desc[0].actual_length, isHighSpeed);
    free(u);
    return r;
}

// ── Continuous feedback ─────────────────────────────────────────────

static bool allocFeedbackUrb(UsbAudioContext *ctx) {
    size_t sz = sizeof(struct usbdevfs_urb) + sizeof(struct usbdevfs_iso_packet_desc);
    ctx->feedbackUrb = (struct usbdevfs_urb *)calloc(1, sz);
    if (!ctx->feedbackUrb) return false;
    ctx->feedbackInFlight = false;
    memset(ctx->feedbackBuffer, 0, sizeof(ctx->feedbackBuffer));
    return true;
}

static bool submitFeedbackUrb(UsbAudioContext *ctx) {
    if (ctx->endpointFeedback <= 0 || !ctx->feedbackUrb || ctx->feedbackInFlight)
        return false;

    int fbLen = ctx->isHighSpeed ? 4 : 3;
    struct usbdevfs_urb *u = ctx->feedbackUrb;
    size_t sz = sizeof(struct usbdevfs_urb) + sizeof(struct usbdevfs_iso_packet_desc);
    memset(u, 0, sz);
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->endpoint = (unsigned char)ctx->endpointFeedback;
    u->buffer = ctx->feedbackBuffer;
    u->buffer_length = fbLen;
    u->number_of_packets = 1;
    u->iso_frame_desc[0].length = (unsigned)fbLen;

    if (ioctl(ctx->fd, USBDEVFS_SUBMITURB, u) < 0) {
        LOGW("submitFeedbackUrb: failed errno=%d (%s)", errno, strerror(errno));
        return false;
    }
    ctx->feedbackInFlight = true;
    return true;
}

static int64_t g_feedbackCount = 0;

static void handleFeedbackCompletion(UsbAudioContext *ctx) {
    ctx->feedbackInFlight = false;
    g_feedbackCount++;

    double newFpmf = parseFeedbackBytes(
            ctx->feedbackBuffer,
            ctx->feedbackUrb->iso_frame_desc[0].actual_length,
            ctx->isHighSpeed);
    if (newFpmf > 0.0) {
        double nominal = ctx->sampleRate / ctx->packetsPerSecond;
        if (newFpmf > nominal * 0.95 && newFpmf < nominal * 1.05) {
            ctx->calibratedFpmf = newFpmf;
            if (g_feedbackCount % 10000 == 0) {
                LOGI("Feedback #%lld: fpp=%.4f (%.1f Hz)",
                     (long long)g_feedbackCount, newFpmf, newFpmf * ctx->packetsPerSecond);
            }
        }
    }

    submitFeedbackUrb(ctx);
}

// ── ISO URB submission / reap ───────────────────────────────────────

static int submitRingUrb(UsbAudioContext *ctx, const int *pktSizes, int numPackets, int totalBytes) {
    UrbSlot *slot = &ctx->ring[ctx->submitIdx];
    struct usbdevfs_urb *u = slot->urb;

    size_t clearSize = sizeof(struct usbdevfs_urb) +
                       numPackets * sizeof(struct usbdevfs_iso_packet_desc);
    memset(u, 0, clearSize);

    u->type = USBDEVFS_URB_TYPE_ISO;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->endpoint = (unsigned char)ctx->endpointOut;
    u->buffer = slot->buffer;
    u->buffer_length = totalBytes;
    u->number_of_packets = numPackets;
    for (int i = 0; i < numPackets; i++)
        u->iso_frame_desc[i].length = (unsigned)pktSizes[i];

    slot->dataLength = totalBytes;

    int ret = ioctl(ctx->fd, USBDEVFS_SUBMITURB, u);
    if (ret < 0) {
        LOGE("SUBMITURB FAILED slot=%d ep=0x%02x bytes=%d pkts=%d errno=%d (%s)",
             ctx->submitIdx, ctx->endpointOut, totalBytes, numPackets, errno, strerror(errno));
        return -1;
    }

    ctx->submitIdx = (ctx->submitIdx + 1) % ctx->numActiveUrbs;
    ctx->urbsInFlight++;
    return 0;
}

static int reapOldestUrb(UsbAudioContext *ctx, int timeoutMs) {
    struct usbdevfs_urb *c = nullptr;
    struct timespec startTs{};
    clock_gettime(CLOCK_MONOTONIC, &startTs);
    const int64_t deadlineMs =
        static_cast<int64_t>(startTs.tv_sec) * 1000LL + startTs.tv_nsec / 1000000LL + timeoutMs;

    while (true) {
        int ret = ioctl(ctx->fd, USBDEVFS_REAPURBNDELAY, &c);
        if (ret == 0 && c != nullptr) {
            if (c == ctx->feedbackUrb) {
                handleFeedbackCompletion(ctx);
                c = nullptr;
                continue;
            }
            ctx->reapIdx = (ctx->reapIdx + 1) % ctx->numActiveUrbs;
            ctx->urbsInFlight--;
            return 0;
        }
        if (ret < 0 && errno != EAGAIN) {
            LOGE("reapOldestUrb: error errno=%d (%s)", errno, strerror(errno));
            return -1;
        }

        struct timespec nowTs{};
        clock_gettime(CLOCK_MONOTONIC, &nowTs);
        const int64_t nowMs =
            static_cast<int64_t>(nowTs.tv_sec) * 1000LL + nowTs.tv_nsec / 1000000LL;
        const int remainingMs = static_cast<int>(deadlineMs - nowMs);
        if (remainingMs <= 0) {
            return -2;
        }

        struct pollfd pfd{};
        pfd.fd = ctx->fd;
        pfd.events = POLLOUT;
        const int pret = poll(&pfd, 1, remainingMs);
        if (pret < 0) {
            if (errno == EINTR) continue;
            LOGE("reapOldestUrb: poll error errno=%d (%s)", errno, strerror(errno));
            return -1;
        }
        if (pret == 0) {
            return -2;
        }
        if (pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) {
            LOGE("reapOldestUrb: poll device disconnected revents=0x%x", pfd.revents);
            return -1;
        }
    }
}

static int drainAllUrbs(UsbAudioContext *ctx) {
    int drained = 0;
    int initialCount = ctx->urbsInFlight;
    LOGI("drainAllUrbs: draining %d URBs (feedback=%s)...",
         initialCount, ctx->feedbackInFlight ? "in-flight" : "idle");

    if (ctx->feedbackInFlight && ctx->feedbackUrb) {
        ioctl(ctx->fd, USBDEVFS_DISCARDURB, ctx->feedbackUrb);
        struct usbdevfs_urb *c = nullptr;
        for (int i = 0; i < 50; i++) {
            if (ioctl(ctx->fd, USBDEVFS_REAPURBNDELAY, &c) == 0 && c == ctx->feedbackUrb) {
                break;
            }
            usleep(100);
        }
        ctx->feedbackInFlight = false;
    }

    while (ctx->urbsInFlight > 0) {
        int result = reapOldestUrb(ctx, 500);
        if (result == 0) {
            drained++;
        } else {
            break;
        }
    }

    if (ctx->urbsInFlight > 0) {
        LOGW("drainAllUrbs: %d/%d reaped naturally, discarding remaining %d",
             drained, initialCount, ctx->urbsInFlight);

        int toDiscard = ctx->urbsInFlight;
        for (int i = 0; i < toDiscard; i++) {
            int slotIdx = (ctx->reapIdx + i) % ctx->numActiveUrbs;
            ioctl(ctx->fd, USBDEVFS_DISCARDURB, ctx->ring[slotIdx].urb);
        }

        int reaped = 0;
        for (int attempt = 0; attempt < 500 && reaped < toDiscard; attempt++) {
            struct usbdevfs_urb *c = nullptr;
            int ret = ioctl(ctx->fd, USBDEVFS_REAPURBNDELAY, &c);
            if (ret == 0 && c != nullptr) {
                reaped++;
            } else if (ret < 0 && errno != EAGAIN) {
                LOGE("drainAllUrbs: reap error errno=%d", errno);
                break;
            } else {
                usleep(1000);
            }
        }
        LOGI("drainAllUrbs: discarded %d, reaped %d completions", toDiscard, reaped);
        drained += reaped;

        for (int i = 0; i < 10; i++) {
            struct usbdevfs_urb *c = nullptr;
            if (ioctl(ctx->fd, USBDEVFS_REAPURBNDELAY, &c) == 0 && c != nullptr) {
                LOGW("drainAllUrbs: flushed stale completion %p", c);
                drained++;
            } else {
                break;
            }
        }
    }

    ctx->urbsInFlight = 0;
    ctx->submitIdx = 0;
    ctx->reapIdx = 0;

    LOGI("drainAllUrbs: drained %d/%d, ring reset", drained, initialCount);
    return drained;
}

// ── JNI entry points ────────────────────────────────────────────────

void submitPcmToUrbs(UsbAudioContext *ctx, const uint8_t *pcmData, int totalBytes);

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioCreate(
        JNIEnv *, jobject, jint fd, jint ifId, jint epOut, jint epFb,
        jint rate, jint ch, jint bits, jint bitResolution, jint maxPkt, jdouble packetsPerSec) {
    double safePps = (packetsPerSec > 0.0) ? packetsPerSec : 8000.0;
    bool isHighSpeed = (safePps > 1500.0);
    int packetsPerUrb = isHighSpeed ? USB_AUDIO_PACKETS_PER_URB : 4;
    int numActiveUrbs = isHighSpeed ? USB_AUDIO_NUM_URBS : 20;
    int32_t clampedRes = (bitResolution > 0 && bitResolution <= bits) ? bitResolution : bits;

    LOGI("Create: fd=%d if=%d ep=0x%02x fb=0x%02x rate=%d ch=%d bits=%d res=%d maxPkt=%d pps=%.1f (%s, %dx%dpkt)",
         fd, ifId, epOut, epFb, rate, ch, bits, clampedRes, maxPkt, safePps,
         isHighSpeed ? "HS" : "FS", numActiveUrbs, packetsPerUrb);

    auto *ctx = new(std::nothrow) UsbAudioContext();
    if (!ctx) return 0;
    ctx->fd = fd;
    ctx->interfaceId = ifId;
    ctx->endpointOut = epOut;
    ctx->endpointFeedback = epFb;
    ctx->sampleRate = rate;
    ctx->channelCount = ch;
    ctx->bitDepth = bits;
    ctx->bitResolution = clampedRes;
    ctx->bytesPerSample = bits / 8;
    ctx->bytesPerFrame = (bits / 8) * ch;
    ctx->maxPacketSize = maxPkt;
    ctx->packetsPerSecond = safePps;
    ctx->isHighSpeed = isHighSpeed;
    ctx->packetsPerUrb = packetsPerUrb;
    ctx->numActiveUrbs = numActiveUrbs;
    ctx->running.store(false);
    ctx->volume.store(0.0f);
    ctx->currentVolume = 0.0f;
    ctx->transferBuffer = nullptr;
    ctx->transferBufferCapacity = 0;
    ctx->mergeScratchBuffer = nullptr;
    ctx->mergeScratchCapacity = 0;
    ctx->eqEngine.configure(rate, ch);
    ctx->framesWritten = 0;
    ctx->interfaceClaimed = true;
    ctx->submitIdx = 0;
    ctx->reapIdx = 0;
    ctx->urbsInFlight = 0;
    ctx->ringAllocated = false;
    ctx->frameAccumulator = 0.0;
    ctx->calibratedFpmf = rate / safePps;
    ctx->residualBytes = 0;
    memset(ctx->residualBuffer, 0, sizeof(ctx->residualBuffer));
    memset(ctx->ring, 0, sizeof(ctx->ring));
    ctx->feedbackUrb = nullptr;
    ctx->feedbackInFlight = false;
    memset(ctx->feedbackBuffer, 0, sizeof(ctx->feedbackBuffer));

    if (!allocRing(ctx)) {
        delete ctx;
        return 0;
    }

    if (!allocFeedbackUrb(ctx)) {
        freeRing(ctx);
        delete ctx;
        return 0;
    }

    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT jboolean JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioSetAltSetting(
        JNIEnv *, jobject, jlong h, jint alt) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return JNI_FALSE;
    struct usbdevfs_setinterface si = {};
    si.interface = (unsigned)ctx->interfaceId;
    si.altsetting = (unsigned)alt;
    int r = ioctl(ctx->fd, USBDEVFS_SETINTERFACE, &si);
    LOGI("setAlt(%d,%d): ret=%d errno=%d", ctx->interfaceId, alt, r, errno);
    return r >= 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioSetSampleRate(
        JNIEnv *, jobject, jlong h, jint rate, jint csId) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return JNI_FALSE;
    ctx->sampleRate = rate;
    ctx->eqEngine.configure(rate, ctx->channelCount);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioSetVolume(
        JNIEnv *, jobject, jlong h, jfloat volume) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return;
    float v = volume;
    if (v < 0.0f) v = 0.0f;
    if (v > 1.0f) v = 1.0f;
    float applied = v * v;
    ctx->volume.store(applied);
    if (!ctx->running.load()) {
        ctx->currentVolume = applied;
    }
    LOGI("nativeUsbAudioSetVolume: req=%.3f, applied=%.4f", volume, applied);
}

JNIEXPORT jboolean JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioStart(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return JNI_FALSE;
    ctx->currentVolume = ctx->volume.load();
    ctx->running.store(true);
    ctx->framesWritten = 0;
    ctx->submitIdx = 0;
    ctx->reapIdx = 0;
    ctx->urbsInFlight = 0;
    ctx->frameAccumulator = 0.0;
    ctx->residualBytes = 0;
    ctx->eqEngine.reset();

    double nominalFpp = ctx->sampleRate / ctx->packetsPerSecond;
    ctx->calibratedFpmf = nominalFpp;

    if (ctx->endpointFeedback > 0) {
        double fb = readFeedback(ctx->fd, ctx->endpointFeedback, ctx->isHighSpeed);
        if (fb >= nominalFpp * 0.95 && fb <= nominalFpp * 1.05) {
            ctx->calibratedFpmf = fb;
            LOGI("Start: initial feedback=%.4f fpp (%.1f Hz), nominal=%.4f (%.1f Hz)",
                 fb, fb * ctx->packetsPerSecond, nominalFpp, nominalFpp * ctx->packetsPerSecond);
        } else {
            LOGW("Start: initial feedback %.4f deviated from nominal %.4f (>5%%), staying on nominal!",
                 fb, nominalFpp);
            ctx->calibratedFpmf = nominalFpp;
        }
        submitFeedbackUrb(ctx);
    }

    LOGI("Start: rate=%d ch=%d bits=%d ring=%d slots×%dpkt pps=%.1f fpp=%.4f feedback=%s",
         ctx->sampleRate, ctx->channelCount, ctx->bitDepth,
         ctx->numActiveUrbs, ctx->packetsPerUrb,
         ctx->packetsPerSecond, ctx->calibratedFpmf,
         ctx->feedbackInFlight ? "continuous" : "none");
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioWrite(
        JNIEnv *env, jobject, jlong h, jfloatArray pcm) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx || !ctx->running.load()) return;

    jint totalSamples = env->GetArrayLength(pcm);
    if (totalSamples <= 0) return;
    int totalFrames = totalSamples / ctx->channelCount;
    int totalBytes = totalSamples * ctx->bytesPerSample;

    if (!ctx->transferBuffer || ctx->transferBufferCapacity < totalBytes) {
        free(ctx->transferBuffer);
        ctx->transferBuffer = (uint8_t *)malloc(totalBytes);
        ctx->transferBufferCapacity = totalBytes;
    }

    struct timespec writeStart, writeEnd;
    clock_gettime(CLOCK_MONOTONIC, &writeStart);
    static long writeCallCount = 0;
    writeCallCount++;

    jfloat *f = env->GetFloatArrayElements(pcm, nullptr);
    if (!f) return;
    ctx->eqEngine.syncFromGlobal();
    float targetVol = ctx->volume.load();
    float curVol = ctx->currentVolume;
    float sr = ctx->sampleRate > 0 ? (float)ctx->sampleRate : 48000.0f;
    float alpha = 1.0f - expf(-1.0f / (sr * 0.008f));
    if (ctx->bitDepth == 16 || ctx->bitDepth == 24 || ctx->bitDepth == 32) {
        ctx->eqEngine.processWithVolume(
                32, true,
                reinterpret_cast<const uint8_t *>(f),
                ctx->bitDepth, ctx->bitResolution, false,
                ctx->transferBuffer,
                totalFrames,
                curVol, targetVol, alpha);
    } else {
        env->ReleaseFloatArrayElements(pcm, f, JNI_ABORT);
        return;
    }
    ctx->currentVolume = curVol;
    env->ReleaseFloatArrayElements(pcm, f, JNI_ABORT);

    submitPcmToUrbs(ctx, ctx->transferBuffer, totalBytes);

    ctx->framesWritten += totalFrames;

    clock_gettime(CLOCK_MONOTONIC, &writeEnd);
    long writeUs = (writeEnd.tv_sec - writeStart.tv_sec) * 1000000L +
                   (writeEnd.tv_nsec - writeStart.tv_nsec) / 1000L;
    if (writeUs > 10000 || writeCallCount % 100 == 0) {
        LOGI("nativeWrite #%ld: %d samples, %ldus (%.1fms), inflight=%d",
             writeCallCount, totalSamples, writeUs, writeUs / 1000.0, ctx->urbsInFlight);
    }

    if (ctx->framesWritten % ctx->sampleRate < (int64_t)totalFrames) {
        LOGI("Write: %lld frames (~%.0f sec) inflight=%d fpp=%.4f (%.1f Hz)",
             (long long)ctx->framesWritten, (double)ctx->framesWritten/ctx->sampleRate,
             ctx->urbsInFlight, ctx->calibratedFpmf, ctx->calibratedFpmf * ctx->packetsPerSecond);
    }
}

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioStop(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return;
    ctx->running.store(false);
    LOGI("Stop: framesWritten=%lld, urbsInFlight=%d",
         (long long)ctx->framesWritten, ctx->urbsInFlight);
}

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeFlush(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return;
    ctx->frameAccumulator = 0.0;
    ctx->residualBytes = 0;
    ctx->framesWritten = 0;
    ctx->eqEngine.reset();
    LOGI("Flush: accumulator, residual buffer, and EQ state reset");
}

JNIEXPORT jint JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeDrainUrbs(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return 0;
    return drainAllUrbs(ctx);
}

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioDestroy(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx) return;
    ctx->running.store(false);
    if (ctx->urbsInFlight > 0 || ctx->feedbackInFlight) {
        drainAllUrbs(ctx);
    }
    free(ctx->feedbackUrb);
    ctx->feedbackUrb = nullptr;
    freeRing(ctx);
    free(ctx->transferBuffer);
    ctx->transferBuffer = nullptr;
    free(ctx->mergeScratchBuffer);
    ctx->mergeScratchBuffer = nullptr;
    ctx->mergeScratchCapacity = 0;
    delete ctx;
    LOGI("Destroyed");
}

JNIEXPORT jboolean JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeIsRunning(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    return (ctx && ctx->running.load()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeGetFramesWritten(
        JNIEnv *, jobject, jlong h) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    return ctx ? ctx->framesWritten : 0;
}

JNIEXPORT jint JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbReset(
        JNIEnv *, jclass, jint fd) {
    LOGI("USBDEVFS_RESET on fd=%d", fd);
    int r = ioctl(fd, USBDEVFS_RESET, 0);
    if (r < 0) {
        LOGE("USBDEVFS_RESET failed: errno=%d (%s)", errno, strerror(errno));
        return -errno;
    }
    LOGI("USBDEVFS_RESET succeeded");
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbReleaseAndRebind(
        JNIEnv *, jclass, jint fd) {
    LOGI("nativeUsbReleaseAndRebind on fd=%d", fd);
    for (int intf = 0; intf <= 3; intf++) {
        ioctl(fd, USBDEVFS_RELEASEINTERFACE, &intf);
        struct usbdevfs_ioctl cmd = {};
        cmd.ifno = intf;
        cmd.ioctl_code = USBDEVFS_CONNECT;
        cmd.data = nullptr;
        ioctl(fd, USBDEVFS_IOCTL, &cmd);
    }
    return 0;
}

} // extern "C" — pause for non-JNI functions

// ── Integer padding / truncation (lossless where widening, zero float) ──

void padInt16ToInt32(const uint8_t *src, uint8_t *dst, int numSamples) {
    auto *out = reinterpret_cast<int32_t *>(dst);
    auto *in16 = reinterpret_cast<const int16_t *>(src);
    for (int i = 0; i < numSamples; i++) out[i] = (int32_t)in16[i] << 16;
}

static void padInt16ToInt24(const uint8_t *src, uint8_t *dst, int numSamples) {
    for (int i = 0; i < numSamples; i++) {
        dst[i * 3] = 0;
        dst[i * 3 + 1] = src[i * 2];
        dst[i * 3 + 2] = src[i * 2 + 1];
    }
}

void shiftInt32From24(const uint8_t *src, uint8_t *dst, int numSamples) {
    auto *out = reinterpret_cast<int32_t *>(dst);
    auto *in32 = reinterpret_cast<const int32_t *>(src);
    for (int i = 0; i < numSamples; i++) out[i] = in32[i] << 8;
}

void padInt24ToInt32(const uint8_t *src, uint8_t *dst, int numSamples) {
    auto *out = reinterpret_cast<int32_t *>(dst);
    for (int i = 0; i < numSamples; i++) {
        int32_t s = src[i * 3] | (src[i * 3 + 1] << 8) | (src[i * 3 + 2] << 16);
        if (s & 0x800000) s |= 0xFF000000;
        out[i] = s << 8;
    }
}

static void truncInt24ToInt16(const uint8_t *src, uint8_t *dst, int numSamples) {
    for (int i = 0; i < numSamples; i++) {
        dst[i * 2] = src[i * 3 + 1];
        dst[i * 2 + 1] = src[i * 3 + 2];
    }
}

static void truncInt32ToInt16(const uint8_t *src, uint8_t *dst, int numSamples) {
    auto *out = reinterpret_cast<int16_t *>(dst);
    auto *in32 = reinterpret_cast<const int32_t *>(src);
    for (int i = 0; i < numSamples; i++) out[i] = (int16_t)(in32[i] >> 16);
}

static void truncInt32ToInt24(const uint8_t *src, uint8_t *dst, int numSamples) {
    auto *in32 = reinterpret_cast<const int32_t *>(src);
    for (int i = 0; i < numSamples; i++) {
        int32_t v = in32[i] >> 8;
        dst[i * 3] = v & 0xFF;
        dst[i * 3 + 1] = (v >> 8) & 0xFF;
        dst[i * 3 + 2] = (v >> 16) & 0xFF;
    }
}

// ── Shared URB submission logic ─────────────────────────────────────

void submitPcmToUrbs(UsbAudioContext *ctx, const uint8_t *pcmData, int totalBytes) {
    const uint8_t *data = pcmData;
    int dataLen = totalBytes;

    if (ctx->residualBytes > 0 && totalBytes > 0) {
        dataLen = ctx->residualBytes + totalBytes;
        if (!ctx->mergeScratchBuffer || ctx->mergeScratchCapacity < dataLen) {
            uint8_t *newBuf = (uint8_t *)realloc(ctx->mergeScratchBuffer, dataLen);
            if (newBuf) {
                ctx->mergeScratchBuffer = newBuf;
                ctx->mergeScratchCapacity = dataLen;
            }
        }
        if (ctx->mergeScratchBuffer && ctx->mergeScratchCapacity >= dataLen) {
            memcpy(ctx->mergeScratchBuffer, ctx->residualBuffer, ctx->residualBytes);
            memcpy(ctx->mergeScratchBuffer + ctx->residualBytes, pcmData, totalBytes);
            data = ctx->mergeScratchBuffer;
        }
        ctx->residualBytes = 0;
    }

    int offset = 0;
    double fpp = ctx->calibratedFpmf;
    int targetPacketsPerUrb = ctx->packetsPerUrb;
    int maxPktAligned = (ctx->maxPacketSize > 0 && ctx->bytesPerFrame > 0)
            ? (ctx->maxPacketSize / ctx->bytesPerFrame) * ctx->bytesPerFrame
            : 0;

    while (offset < dataLen && ctx->running.load()) {
        int pktSizes[USB_AUDIO_PACKETS_PER_URB];
        int numPackets = 0;
        int urbBytes = 0;
        double savedAcc = ctx->frameAccumulator;

        for (int p = 0; p < targetPacketsPerUrb; p++) {
            int remaining = dataLen - offset - urbBytes;
            if (remaining <= 0) break;

            ctx->frameAccumulator += fpp;
            int frames = (int)ctx->frameAccumulator;
            ctx->frameAccumulator -= frames;
            int b = frames * ctx->bytesPerFrame;

            if (maxPktAligned > 0 && b > maxPktAligned) {
                b = maxPktAligned;
            }
            if (b <= 0) break;

            if (b > remaining || urbBytes + b > USB_AUDIO_URB_BUFFER_SIZE) {
                break;
            }

            pktSizes[p] = b;
            urbBytes += b;
            numPackets++;
        }
        if (numPackets <= 0 || urbBytes <= 0) {
            ctx->frameAccumulator = savedAcc;
            break;
        }

        if (numPackets < targetPacketsPerUrb) {
            ctx->frameAccumulator = savedAcc;
            int leftover = dataLen - offset;
            if (leftover > 0 && leftover < (int)sizeof(ctx->residualBuffer)) {
                memcpy(ctx->residualBuffer, data + offset, leftover);
                ctx->residualBytes = leftover;
            }
            break;
        }

        if (ctx->urbsInFlight >= ctx->numActiveUrbs) {
            int result = reapOldestUrb(ctx, 500);
            if (result == -2) {
                LOGE("submitPcmToUrbs: reap timeout, inflight=%d", ctx->urbsInFlight);
                drainAllUrbs(ctx);
                ctx->running.store(false);
                return;
            } else if (result < 0) {
                ctx->running.store(false);
                return;
            }
        }

        UrbSlot *slot = &ctx->ring[ctx->submitIdx];
        memcpy(slot->buffer, data + offset, urbBytes);

        if (submitRingUrb(ctx, pktSizes, numPackets, urbBytes) < 0) {
            LOGE("submitPcmToUrbs: submit failed, stopping stream");
            ctx->running.store(false);
            return;
        }
        offset += urbBytes;
    }

    int leftover = dataLen - offset;
    if (leftover > 0 && leftover < (int)sizeof(ctx->residualBuffer) && ctx->residualBytes == 0) {
        memcpy(ctx->residualBuffer, data + offset, leftover);
        ctx->residualBytes = leftover;
    }
}

static void scaleRawInt16Ramped(
        const uint8_t *src, uint8_t *dst, int totalFrames, int channels, int dstBitDepth,
        float &curVol, float targetVol, float alpha) {
    const auto *in = reinterpret_cast<const int16_t *>(src);
    int idx = 0;
    if (dstBitDepth == 16) {
        auto *out = reinterpret_cast<int16_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                out[idx] = (int16_t)(in[idx] * curVol);
            }
        }
    } else if (dstBitDepth == 24) {
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t scaled = (int32_t)(((int32_t)in[idx] << 8) * (double)curVol);
                dst[idx * 3] = scaled & 0xFF;
                dst[idx * 3 + 1] = (scaled >> 8) & 0xFF;
                dst[idx * 3 + 2] = (scaled >> 16) & 0xFF;
            }
        }
    } else if (dstBitDepth == 32) {
        auto *out = reinterpret_cast<int32_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t scaled = (int32_t)(((int32_t)in[idx] << 16) * (double)curVol);
                out[idx] = scaled;
            }
        }
    }
}

static void scaleRawInt24Ramped(
        const uint8_t *src, uint8_t *dst, int totalFrames, int channels, int dstBitDepth,
        float &curVol, float targetVol, float alpha) {
    int idx = 0;
    if (dstBitDepth == 16) {
        auto *out = reinterpret_cast<int16_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t val = (int32_t)(src[idx * 3] | (src[idx * 3 + 1] << 8) | (src[idx * 3 + 2] << 16));
                if (val & 0x800000) val |= 0xFF000000;
                int32_t scaled = (int32_t)(val * (double)curVol);
                out[idx] = (int16_t)(scaled >> 8);
            }
        }
    } else if (dstBitDepth == 24) {
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t val = (int32_t)(src[idx * 3] | (src[idx * 3 + 1] << 8) | (src[idx * 3 + 2] << 16));
                if (val & 0x800000) val |= 0xFF000000;
                int32_t scaled = (int32_t)(val * (double)curVol);
                dst[idx * 3] = scaled & 0xFF;
                dst[idx * 3 + 1] = (scaled >> 8) & 0xFF;
                dst[idx * 3 + 2] = (scaled >> 16) & 0xFF;
            }
        }
    } else if (dstBitDepth == 32) {
        auto *out = reinterpret_cast<int32_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t val = (int32_t)(src[idx * 3] | (src[idx * 3 + 1] << 8) | (src[idx * 3 + 2] << 16));
                if (val & 0x800000) val |= 0xFF000000;
                int32_t scaled = (int32_t)(val * (double)curVol);
                out[idx] = scaled << 8;
            }
        }
    }
}

static void scaleRawInt32Ramped(
        const uint8_t *src, uint8_t *dst, int totalFrames, int channels, int dstBitDepth,
        float &curVol, float targetVol, float alpha) {
    const auto *in = reinterpret_cast<const int32_t *>(src);
    int idx = 0;
    if (dstBitDepth == 16) {
        auto *out = reinterpret_cast<int16_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t scaled = (int32_t)(in[idx] * (double)curVol);
                out[idx] = (int16_t)(scaled >> 16);
            }
        }
    } else if (dstBitDepth == 24) {
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                int32_t scaled = (int32_t)(in[idx] * (double)curVol);
                int32_t v = scaled >> 8;
                dst[idx * 3] = v & 0xFF;
                dst[idx * 3 + 1] = (v >> 8) & 0xFF;
                dst[idx * 3 + 2] = (v >> 16) & 0xFF;
            }
        }
    } else if (dstBitDepth == 32) {
        auto *out = reinterpret_cast<int32_t *>(dst);
        for (int f = 0; f < totalFrames; f++) {
            curVol += (targetVol - curVol) * alpha;
            if (fabsf(targetVol - curVol) < 1e-5f) curVol = targetVol;
            for (int c = 0; c < channels; c++, idx++) {
                out[idx] = (int32_t)(in[idx] * (double)curVol);
            }
        }
    }
}

// ── Raw bytes write (no float, for integer PCM path) ────────────────

extern "C" {

JNIEXPORT void JNICALL
Java_com_decent_usbaudio_UsbAudioStream_nativeUsbAudioWriteRaw(
        JNIEnv *env, jobject, jlong h, jbyteArray pcm, jint inputBitDepth) {
    auto *ctx = reinterpret_cast<UsbAudioContext *>(h);
    if (!ctx || !ctx->running.load()) return;

    jint inputBytes = env->GetArrayLength(pcm);
    if (inputBytes <= 0) return;

    int inputBps = inputBitDepth / 8;
    if (inputBps <= 0) return;
    int totalSamples = inputBytes / inputBps;
    int totalFrames = totalSamples / ctx->channelCount;
    int outputBytes = totalSamples * ctx->bytesPerSample;

    if (!ctx->transferBuffer || ctx->transferBufferCapacity < outputBytes) {
        free(ctx->transferBuffer);
        ctx->transferBuffer = (uint8_t *)malloc(outputBytes);
        ctx->transferBufferCapacity = outputBytes;
    }

    jbyte *rawData = env->GetByteArrayElements(pcm, nullptr);
    if (!rawData) return;

    ctx->eqEngine.syncFromGlobal();
    float targetVol = ctx->volume.load();
    float curVol = ctx->currentVolume;
    if (!ctx->eqEngine.isEnabled() && targetVol >= 0.9999f && curVol >= 0.9999f) {
        ctx->currentVolume = 1.0f;
        if (inputBitDepth == ctx->bitDepth) {
            memcpy(ctx->transferBuffer, rawData, inputBytes);
        } else if (inputBitDepth == 16 && ctx->bitDepth == 24) {
            padInt16ToInt24((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else if (inputBitDepth == 16 && ctx->bitDepth == 32) {
            padInt16ToInt32((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else if (inputBitDepth == 24 && ctx->bitDepth == 16) {
            truncInt24ToInt16((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else if (inputBitDepth == 24 && ctx->bitDepth == 32) {
            padInt24ToInt32((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else if (inputBitDepth == 32 && ctx->bitDepth == 16) {
            truncInt32ToInt16((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else if (inputBitDepth == 32 && ctx->bitDepth == 24) {
            truncInt32ToInt24((const uint8_t *)rawData, ctx->transferBuffer, totalSamples);
        } else {
            LOGE("WriteRaw: unsupported bit-depth conversion %d → %d", inputBitDepth, ctx->bitDepth);
            env->ReleaseByteArrayElements(pcm, rawData, JNI_ABORT);
            return;
        }
    } else {
        float sr = ctx->sampleRate > 0 ? (float)ctx->sampleRate : 48000.0f;
        float alpha = 1.0f - expf(-1.0f / (sr * 0.008f));
        if (inputBitDepth == 16 || inputBitDepth == 24 || inputBitDepth == 32) {
            ctx->eqEngine.processWithVolume(
                    inputBitDepth, false,
                    (const uint8_t *)rawData,
                    ctx->bitDepth, ctx->bitResolution, false,
                    ctx->transferBuffer,
                    totalFrames,
                    curVol, targetVol, alpha);
        } else {
            LOGE("WriteRaw: unsupported bit-depth for EQ/volume processing: %d", inputBitDepth);
            env->ReleaseByteArrayElements(pcm, rawData, JNI_ABORT);
            return;
        }
        ctx->currentVolume = curVol;
    }

    env->ReleaseByteArrayElements(pcm, rawData, JNI_ABORT);

    submitPcmToUrbs(ctx, ctx->transferBuffer, outputBytes);

    ctx->framesWritten += totalFrames;
    if (ctx->framesWritten % ctx->sampleRate < (int64_t)totalFrames) {
        LOGI("WriteRaw: %lld frames (~%.0f sec) inflight=%d inputBits=%d fpp=%.4f fb#%lld",
             (long long)ctx->framesWritten, (double)ctx->framesWritten/ctx->sampleRate,
             ctx->urbsInFlight, inputBitDepth, ctx->calibratedFpmf, (long long)g_feedbackCount);
    }
}

} // extern "C"
