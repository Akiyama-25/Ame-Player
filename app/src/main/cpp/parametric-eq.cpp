#include "parametric-eq.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace ame {
namespace eq {

namespace {

constexpr double kPi = 3.1415926535897932384626433832795;
constexpr double kDenormalThreshold = 1e-25;
constexpr double kSoftLimitThreshold = 0.999;
constexpr double kSoftLimitHeadroom = 1.0 - kSoftLimitThreshold;
constexpr double kCrossfadeSeconds = 0.008;

inline double flushDenormal(double z) {
    return (std::abs(z) < kDenormalThreshold) ? 0.0 : z;
}

inline double softLimit(double x) {
    if (!std::isfinite(x)) return 0.0;
    const double ax = std::abs(x);
    if (ax <= kSoftLimitThreshold) return x;
    const double sign = (x >= 0.0) ? 1.0 : -1.0;
    const double excess = ax - kSoftLimitThreshold;
    double limited = kSoftLimitThreshold + kSoftLimitHeadroom * std::tanh(excess / kSoftLimitHeadroom);
    if (limited > 1.0) limited = 1.0;
    return sign * limited;
}

inline double readInt16(const uint8_t* src, int32_t idx) {
    int16_t v = 0;
    std::memcpy(&v, src + static_cast<size_t>(idx) * 2, sizeof(v));
    return static_cast<double>(v) * (1.0 / 32768.0);
}

inline double readInt24(const uint8_t* src, int32_t idx) {
    const size_t o = static_cast<size_t>(idx) * 3;
    int32_t v = static_cast<int32_t>(
            static_cast<uint32_t>(src[o]) |
            (static_cast<uint32_t>(src[o + 1]) << 8) |
            (static_cast<uint32_t>(src[o + 2]) << 16));
    if (v & 0x800000) v |= static_cast<int32_t>(0xFF000000u);
    return static_cast<double>(v) * (1.0 / 8388608.0);
}

inline double readInt32(const uint8_t* src, int32_t idx) {
    int32_t v = 0;
    std::memcpy(&v, src + static_cast<size_t>(idx) * 4, sizeof(v));
    return static_cast<double>(v) * (1.0 / 2147483648.0);
}

inline double readFloat32(const uint8_t* src, int32_t idx) {
    float v = 0.0f;
    std::memcpy(&v, src + static_cast<size_t>(idx) * 4, sizeof(v));
    return std::isfinite(v) ? static_cast<double>(v) : 0.0;
}

inline double readSample(int32_t srcBitDepth, bool srcIsFloat, const uint8_t* src, int32_t idx) {
    if (srcIsFloat) return readFloat32(src, idx);
    switch (srcBitDepth) {
        case 16: return readInt16(src, idx);
        case 24: return readInt24(src, idx);
        case 32: return readInt32(src, idx);
        default: return 0.0;
    }
}

inline int32_t clampToRange(int64_t v, int64_t minVal, int64_t maxVal) {
    if (v < minVal) return static_cast<int32_t>(minVal);
    if (v > maxVal) return static_cast<int32_t>(maxVal);
    return static_cast<int32_t>(v);
}

inline void writeInt16Dithered(uint8_t* dst, int32_t idx, double sample, double dither) {
    const double scaled = softLimit(sample) * 32768.0 + dither;
    const int16_t v = static_cast<int16_t>(
            clampToRange(static_cast<int64_t>(std::llround(scaled)), -32768, 32767));
    std::memcpy(dst + static_cast<size_t>(idx) * 2, &v, sizeof(v));
}

inline void writeInt24Dithered(uint8_t* dst, int32_t idx, double sample, double dither) {
    const double scaled = softLimit(sample) * 8388608.0 + dither;
    const int32_t v = clampToRange(static_cast<int64_t>(std::llround(scaled)), -8388608, 8388607);
    const size_t o = static_cast<size_t>(idx) * 3;
    dst[o] = static_cast<uint8_t>(v & 0xFF);
    dst[o + 1] = static_cast<uint8_t>((v >> 8) & 0xFF);
    dst[o + 2] = static_cast<uint8_t>((v >> 16) & 0xFF);
}

inline void writeInt32Dithered(
        uint8_t* dst, int32_t idx, double sample, int32_t effectiveBitDepth, double dither) {
    int32_t out = 0;
    if (effectiveBitDepth <= 16) {
        const double scaled = softLimit(sample) * 32768.0 + dither;
        const int32_t v16 = clampToRange(static_cast<int64_t>(std::llround(scaled)), -32768, 32767);
        out = static_cast<int32_t>(static_cast<uint32_t>(v16) << 16);
    } else if (effectiveBitDepth <= 24) {
        const double scaled = softLimit(sample) * 8388608.0 + dither;
        const int32_t v24 = clampToRange(static_cast<int64_t>(std::llround(scaled)), -8388608, 8388607);
        out = static_cast<int32_t>(static_cast<uint32_t>(v24) << 8);
    } else {
        const double scaled = softLimit(sample) * 2147483648.0 + dither;
        double rounded = std::round(scaled);
        if (rounded > 2147483647.0) rounded = 2147483647.0;
        if (rounded < -2147483648.0) rounded = -2147483648.0;
        out = static_cast<int32_t>(rounded);
    }
    std::memcpy(dst + static_cast<size_t>(idx) * 4, &out, sizeof(out));
}

inline void writeFloat32(uint8_t* dst, int32_t idx, double sample) {
    const float v = static_cast<float>(softLimit(sample));
    std::memcpy(dst + static_cast<size_t>(idx) * 4, &v, sizeof(v));
}

} // namespace

// ── GlobalEqStore ───────────────────────────────────────────────────

GlobalEqStore& GlobalEqStore::instance() {
    static GlobalEqStore store;
    return store;
}

void GlobalEqStore::update(const EqConfig& config) {
    std::lock_guard<std::mutex> lock(writeMutex_);
    const uint64_t cur = version_.load(std::memory_order_relaxed);
    version_.store(cur + 1, std::memory_order_release); // odd = write in progress
    config_ = config;
    if (config_.bandCount < 0) config_.bandCount = 0;
    if (config_.bandCount > kMaxBands) config_.bandCount = kMaxBands;
    version_.store(cur + 2, std::memory_order_release); // even = stable
}

bool GlobalEqStore::loadIfChanged(EqConfig& out, uint64_t& lastSeenVersion) const {
    const uint64_t v0 = version_.load(std::memory_order_acquire);
    if (v0 == lastSeenVersion) {
        return false;
    }

    for (int attempt = 0; attempt < 4; ++attempt) {
        const uint64_t v1 = version_.load(std::memory_order_acquire);
        if ((v1 & 1ULL) != 0ULL) {
            continue;
        }
        if (v1 == lastSeenVersion) {
            return false;
        }
        EqConfig tmp = config_;
        std::atomic_thread_fence(std::memory_order_acquire);
        const uint64_t v2 = version_.load(std::memory_order_acquire);
        if (v1 == v2) {
            out = tmp;
            lastSeenVersion = v2;
            return true;
        }
    }
    return false;
}

// ── ParametricEqEngine::FilterBank ──────────────────────────────────

void ParametricEqEngine::FilterBank::clearStates() {
    for (int32_t b = 0; b < kMaxBands; ++b) {
        for (int32_t c = 0; c < kMaxChannels; ++c) {
            states[b][c].z1 = 0.0;
            states[b][c].z2 = 0.0;
        }
    }
}

double ParametricEqEngine::FilterBank::processSample(double x, int32_t channel) {
    if (!enabled) {
        return x;
    }
    double s = x * preampGain;
    for (int32_t b = 0; b < bandCount; ++b) {
        const BiquadCoeffs& c = coeffs[b];
        if (!c.active) continue;
        BiquadState& st = states[b][channel];
        const double y = c.b0 * s + st.z1;
        const double nz1 = c.b1 * s - c.a1 * y + st.z2;
        const double nz2 = c.b2 * s - c.a2 * y;
        st.z1 = flushDenormal(nz1);
        st.z2 = flushDenormal(nz2);
        s = y;
    }
    return s;
}

// ── ParametricEqEngine ──────────────────────────────────────────────

ParametricEqEngine::ParametricEqEngine() = default;

void ParametricEqEngine::configure(int32_t sampleRate, int32_t channels) {
    sampleRate_ = (sampleRate > 0) ? static_cast<double>(sampleRate) : 48000.0;
    channels_ = std::max(1, std::min(kMaxChannels, channels));
    configured_ = true;
    crossfading_ = false;
    crossfadePos_ = 0;
    crossfadeTotal_ = std::max(1, static_cast<int32_t>(std::llround(sampleRate_ * kCrossfadeSeconds)));

    // Sync any latest global config immediately without crossfade.
    GlobalEqStore::instance().loadIfChanged(currentConfig_, lastGlobalVersion_);
    applyConfig(currentConfig_, false);
}

void ParametricEqEngine::reset() {
    banks_[0].clearStates();
    banks_[1].clearStates();
    crossfading_ = false;
    crossfadePos_ = 0;
}

void ParametricEqEngine::syncFromGlobal() {
    if (!configured_) return;
    EqConfig updated{};
    if (GlobalEqStore::instance().loadIfChanged(updated, lastGlobalVersion_)) {
        currentConfig_ = updated;
        applyConfig(currentConfig_, true);
    }
}

void ParametricEqEngine::setLocalConfig(
        bool enabled, double preampDb, const BandParam* bands, int32_t count, bool allowCrossfade) {
    EqConfig cfg{};
    cfg.enabled = enabled;
    cfg.preampDb = preampDb;
    const int32_t clamped = (bands != nullptr && count > 0) ? std::min(count, kMaxBands) : 0;
    cfg.bandCount = clamped;
    for (int32_t i = 0; i < clamped; ++i) {
        cfg.bands[i] = bands[i];
    }
    currentConfig_ = cfg;
    applyConfig(currentConfig_, allowCrossfade && configured_);
}

void ParametricEqEngine::applyConfig(const EqConfig& cfg, bool allowCrossfade) {
    const bool wasEnabled = activeEnabled_;
    if (!allowCrossfade || !configured_ || (!wasEnabled && !cfg.enabled)) {
        buildBank(banks_[activeBank_], cfg, sampleRate_);
        banks_[activeBank_].clearStates();
        banks_[prevBank_].clearStates();
        activeEnabled_ = banks_[activeBank_].enabled;
        crossfading_ = false;
        crossfadePos_ = 0;
        return;
    }

    prevBank_ = activeBank_;
    activeBank_ = 1 - activeBank_;
    buildBank(banks_[activeBank_], cfg, sampleRate_);
    banks_[activeBank_].clearStates();
    activeEnabled_ = banks_[activeBank_].enabled;

    crossfadeTotal_ = std::max(1, static_cast<int32_t>(std::llround(sampleRate_ * kCrossfadeSeconds)));
    crossfadePos_ = 0;
    crossfading_ = true;
}

void ParametricEqEngine::buildBank(FilterBank& bank, const EqConfig& cfg, double sampleRate) {
    bank.enabled = cfg.enabled;
    if (!cfg.enabled) {
        bank.preampGain = 1.0;
        bank.bandCount = 0;
        return;
    }

    if (std::isfinite(cfg.preampDb)) {
        const double clampedDb = std::max(-60.0, std::min(24.0, cfg.preampDb));
        bank.preampGain = std::pow(10.0, clampedDb / 20.0);
    } else {
        bank.preampGain = 1.0;
    }

    const int32_t n = std::max(0, std::min(kMaxBands, cfg.bandCount));
    bank.bandCount = n;
    for (int32_t i = 0; i < n; ++i) {
        bank.coeffs[i] = designBiquad(cfg.bands[i], sampleRate);
    }
}

BiquadCoeffs ParametricEqEngine::designBiquad(const BandParam& band, double sampleRate) {
    BiquadCoeffs out{};
    if (!std::isfinite(sampleRate) || sampleRate <= 0.0 ||
        !std::isfinite(band.fc) || !std::isfinite(band.gainDb) || !std::isfinite(band.q) ||
        band.fc <= 0.0 || band.fc >= sampleRate * 0.49 ||
        band.q <= 0.01 || std::abs(band.gainDb) < 1e-4) {
        out.active = false;
        return out;
    }

    const double A = std::pow(10.0, band.gainDb / 40.0);
    const double w = 2.0 * kPi * band.fc / sampleRate;
    const double c = std::cos(w);
    const double sn = std::sin(w);
    const double al = sn / (2.0 * band.q);
    const double s = 2.0 * std::sqrt(A) * al;

    double b0 = 1.0;
    double b1 = 0.0;
    double b2 = 0.0;
    double a0 = 1.0;
    double a1 = 0.0;
    double a2 = 0.0;

    switch (band.type) {
        case FilterType::Peak:
            b0 = 1.0 + al * A;
            b1 = -2.0 * c;
            b2 = 1.0 - al * A;
            a0 = 1.0 + al / A;
            a1 = -2.0 * c;
            a2 = 1.0 - al / A;
            break;
        case FilterType::LowShelf:
            b0 = A * ((A + 1.0) - (A - 1.0) * c + s);
            b1 = 2.0 * A * ((A - 1.0) - (A + 1.0) * c);
            b2 = A * ((A + 1.0) - (A - 1.0) * c - s);
            a0 = (A + 1.0) + (A - 1.0) * c + s;
            a1 = -2.0 * ((A - 1.0) + (A + 1.0) * c);
            a2 = (A + 1.0) + (A - 1.0) * c - s;
            break;
        case FilterType::HighShelf:
            b0 = A * ((A + 1.0) + (A - 1.0) * c + s);
            b1 = -2.0 * A * ((A - 1.0) + (A + 1.0) * c);
            b2 = A * ((A + 1.0) + (A - 1.0) * c - s);
            a0 = (A + 1.0) - (A - 1.0) * c + s;
            a1 = 2.0 * ((A - 1.0) - (A + 1.0) * c);
            a2 = (A + 1.0) - (A - 1.0) * c - s;
            break;
        default:
            out.active = false;
            return out;
    }

    if (!std::isfinite(a0) || std::abs(a0) < 1e-18) {
        out.active = false;
        return out;
    }

    const double invA0 = 1.0 / a0;
    out.b0 = b0 * invA0;
    out.b1 = b1 * invA0;
    out.b2 = b2 * invA0;
    out.a1 = a1 * invA0;
    out.a2 = a2 * invA0;

    if (!std::isfinite(out.b0) || !std::isfinite(out.b1) || !std::isfinite(out.b2) ||
        !std::isfinite(out.a1) || !std::isfinite(out.a2)) {
        out = BiquadCoeffs{};
        return out;
    }

    out.active = true;
    return out;
}

bool ParametricEqEngine::processPcmBuffer(
        int32_t encoding, const uint8_t* src, uint8_t* dst, int32_t numBytes) {
    if (!src || !dst || numBytes <= 0 || !configured_) return false;
    if (!isEnabled()) return false;

    int32_t bitDepth = 0;
    bool isFloat = false;
    switch (encoding) {
        case kEncodingPcm16: bitDepth = 16; break;
        case kEncodingPcm24: bitDepth = 24; break;
        case kEncodingPcm32: bitDepth = 32; break;
        case kEncodingPcmFloat: bitDepth = 32; isFloat = true; break;
        default: return false;
    }

    const int32_t bytesPerSample = bitDepth / 8;
    const int32_t bytesPerFrame = bytesPerSample * channels_;
    if (bytesPerFrame <= 0) return false;
    const int32_t totalFrames = numBytes / bytesPerFrame;
    if (totalFrames <= 0) return false;

    float unityVol = 1.0f;
    processWithVolume(bitDepth, isFloat, src, bitDepth, bitDepth, isFloat, dst, totalFrames, unityVol, 1.0f, 1.0f);
    return true;
}

void ParametricEqEngine::processWithVolume(
        int32_t srcBitDepth, bool srcIsFloat,
        const uint8_t* src,
        int32_t dstBitDepth, int32_t effectiveBitDepth, bool dstIsFloat,
        uint8_t* dst,
        int32_t totalFrames,
        float& curVol, float targetVol, float alpha) {
    if (!src || !dst || totalFrames <= 0) return;

    const int32_t ch = channels_;
    const bool applyVol = (std::abs(targetVol - 1.0f) >= 1e-5f) || (std::abs(curVol - 1.0f) >= 1e-5f);
    const bool eqActive = activeEnabled_;
    const int32_t effBits = (effectiveBitDepth > 0 && effectiveBitDepth <= dstBitDepth)
            ? effectiveBitDepth
            : dstBitDepth;

    int32_t idx = 0;
    for (int32_t f = 0; f < totalFrames; ++f) {
        if (applyVol) {
            curVol += (targetVol - curVol) * alpha;
            if (std::abs(targetVol - curVol) < 1e-5f) curVol = targetVol;
        }
        const double vol = applyVol ? static_cast<double>(curVol) : 1.0;

        double fade = 1.0;
        const bool isCrossfadingFrame = crossfading_;
        if (isCrossfadingFrame) {
            fade = static_cast<double>(crossfadePos_ + 1) / static_cast<double>(crossfadeTotal_);
            if (fade >= 1.0) fade = 1.0;
            ++crossfadePos_;
            if (crossfadePos_ >= crossfadeTotal_) {
                crossfading_ = false;
                crossfadePos_ = 0;
                banks_[prevBank_].clearStates();
            }
        }

        for (int32_t c = 0; c < ch; ++c, ++idx) {
            const double x = readSample(srcBitDepth, srcIsFloat, src, idx);
            double y = x;
            if (isCrossfadingFrame) {
                const double yOld = banks_[prevBank_].processSample(x, c);
                const double yNew = banks_[activeBank_].processSample(x, c);
                y = yOld * (1.0 - fade) + yNew * fade;
            } else if (eqActive) {
                y = banks_[activeBank_].processSample(x, c);
            }
            y *= vol;

            if (dstIsFloat) {
                writeFloat32(dst, idx, y);
            } else {
                switch (dstBitDepth) {
                    case 16:
                        writeInt16Dithered(dst, idx, y, prng_.nextTpdf());
                        break;
                    case 24:
                        writeInt24Dithered(dst, idx, y, prng_.nextTpdf());
                        break;
                    case 32:
                        writeInt32Dithered(dst, idx, y, effBits, prng_.nextTpdf());
                        break;
                    default:
                        break;
                }
            }
        }
    }
}

} // namespace eq
} // namespace ame
