#pragma once

#include <atomic>
#include <cstdint>
#include <mutex>

namespace ame {
namespace eq {

constexpr int32_t kMaxBands = 32;
constexpr int32_t kMaxChannels = 8;

// Android AudioFormat / Media3 encoding constants
constexpr int32_t kEncodingPcm16 = 2;
constexpr int32_t kEncodingPcmFloat = 4;
constexpr int32_t kEncodingPcm24 = 0x15;
constexpr int32_t kEncodingPcm32 = 0x16;

enum class FilterType : int32_t {
    Peak = 0,
    LowShelf = 1,
    HighShelf = 2,
};

struct BandParam {
    FilterType type = FilterType::Peak;
    double fc = 1000.0;
    double gainDb = 0.0;
    double q = 1.0;
};

struct EqConfig {
    bool enabled = false;
    double preampDb = 0.0;
    int32_t bandCount = 0;
    BandParam bands[kMaxBands]{};
};

struct BiquadCoeffs {
    bool active = false;
    double b0 = 1.0;
    double b1 = 0.0;
    double b2 = 0.0;
    double a1 = 0.0;
    double a2 = 0.0;
};

struct BiquadState {
    double z1 = 0.0;
    double z2 = 0.0;
};

/**
 * Lock-free reader / mutex-serialized writer global EQ configuration store.
 * Uses an even/odd seqlock version counter so the real-time audio thread reads
 * snapshots with zero locks and zero heap allocations.
 */
class GlobalEqStore {
public:
    static GlobalEqStore& instance();

    void update(const EqConfig& config);
    bool loadIfChanged(EqConfig& out, uint64_t& lastSeenVersion) const;
    uint64_t version() const { return version_.load(std::memory_order_acquire); }

private:
    GlobalEqStore() = default;

    std::mutex writeMutex_;
    std::atomic<uint64_t> version_{0};
    EqConfig config_{};
};

/**
 * High-precision double-precision parametric EQ engine (Transposed Direct Form II).
 * - Zero heap allocations during audio processing.
 * - Lock-free sync from GlobalEqStore.
 * - Dual filter banks for smooth 8 ms linear crossfade on mid-stream parameter updates.
 * - Soft limiter above 0.999 with hard [-1.0, 1.0] clamp.
 * - TPDF dither via xorshift64* PRNG scaled to 1 LSB of effectiveBitDepth.
 */
class ParametricEqEngine {
public:
    ParametricEqEngine();

    void configure(int32_t sampleRate, int32_t channels);
    void reset();

    /**
     * Lock-free check of GlobalEqStore. If a new config version is available,
     * builds it into the inactive bank and starts an 8 ms linear crossfade.
     */
    void syncFromGlobal();

    /**
     * Directly apply a local configuration (primarily for unit testing).
     * Crossfades when already configured and allowCrossfade is true.
     */
    void setLocalConfig(bool enabled, double preampDb, const BandParam* bands, int32_t count,
                        bool allowCrossfade = true);

    bool isEnabled() const { return activeEnabled_ || crossfading_; }

    /**
     * Process an interleaved PCM buffer for Media3 AudioProcessor.
     * Encoding: 2 (PCM16), 0x15 (PCM24 packed LE), 0x16 (PCM32), 4 (PCM Float32).
     * Returns true if EQ processed src into dst; false if bypassed/unsupported.
     */
    bool processPcmBuffer(int32_t encoding, const uint8_t* src, uint8_t* dst, int32_t numBytes);

    /**
     * Process interleaved PCM with per-frame exponential volume ramp, soft limiter,
     * and TPDF dither at effectiveBitDepth into dstBitDepth container.
     * For 24-in-32 (dstBitDepth == 32 && effectiveBitDepth == 24), dithers & quantizes
     * at 24-bit and shifts left 8 bits (low 8 bits are strictly 0).
     */
    void processWithVolume(
            int32_t srcBitDepth, bool srcIsFloat,
            const uint8_t* src,
            int32_t dstBitDepth, int32_t effectiveBitDepth, bool dstIsFloat,
            uint8_t* dst,
            int32_t totalFrames,
            float& curVol, float targetVol, float alpha);

private:
    struct FilterBank {
        bool enabled = false;
        double preampGain = 1.0;
        int32_t bandCount = 0;
        BiquadCoeffs coeffs[kMaxBands]{};
        BiquadState states[kMaxBands][kMaxChannels]{};

        void clearStates();
        double processSample(double x, int32_t channel);
    };

    class Xorshift64Star {
    public:
        explicit Xorshift64Star(uint64_t seed = 0x9E3779B97F4A7C15ULL)
            : state_(seed ? seed : 0x9E3779B97F4A7C15ULL) {}

        uint64_t nextU64() {
            uint64_t x = state_;
            x ^= x >> 12;
            x ^= x << 25;
            x ^= x >> 27;
            state_ = x;
            return x * 0x2545F4914F6CDD1DULL;
        }

        double nextUniform() {
            return static_cast<double>(nextU64() >> 11) * (1.0 / 9007199254740992.0);
        }

        double nextTpdf() {
            return nextUniform() - nextUniform();
        }

    private:
        uint64_t state_;
    };

    void applyConfig(const EqConfig& cfg, bool allowCrossfade);
    static void buildBank(FilterBank& bank, const EqConfig& cfg, double sampleRate);
    static BiquadCoeffs designBiquad(const BandParam& band, double sampleRate);

    double sampleRate_ = 48000.0;
    int32_t channels_ = 2;
    bool configured_ = false;

    uint64_t lastGlobalVersion_ = 0;
    EqConfig currentConfig_{};

    FilterBank banks_[2]{};
    int32_t activeBank_ = 0;
    int32_t prevBank_ = 1;
    bool activeEnabled_ = false;

    bool crossfading_ = false;
    int32_t crossfadePos_ = 0;
    int32_t crossfadeTotal_ = 1;

    Xorshift64Star prng_{};
};

} // namespace eq
} // namespace ame
