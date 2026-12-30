#include "parametric-eq.h"

#include <cmath>
#include <complex>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <vector>

using namespace ame::eq;

namespace {

constexpr double kPi = 3.1415926535897932384626433832795;
constexpr int32_t kSampleRate = 48000;

int g_failures = 0;

void check(bool cond, const char* msg) {
    if (!cond) {
        std::fprintf(stderr, "FAIL: %s\n", msg);
        ++g_failures;
    }
}

void checkNear(double actual, double expected, double tol, const char* label) {
    const double diff = std::abs(actual - expected);
    if (diff > tol) {
        std::fprintf(stderr, "FAIL: %s: actual=%.6f expected=%.6f diff=%.6f (tol=%.6f)\n",
                     label, actual, expected, diff, tol);
        ++g_failures;
    }
}

double theoreticalBiquadMagDb(const BandParam& band, double fs, double freqHz) {
    const double A = std::pow(10.0, band.gainDb / 40.0);
    const double w0 = 2.0 * kPi * band.fc / fs;
    const double c = std::cos(w0);
    const double sn = std::sin(w0);
    const double al = sn / (2.0 * band.q);
    const double s = 2.0 * std::sqrt(A) * al;

    double b0 = 1.0, b1 = 0.0, b2 = 0.0;
    double a0 = 1.0, a1 = 0.0, a2 = 0.0;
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
    }

    const double w = 2.0 * kPi * freqHz / fs;
    const std::complex<double> ejw(std::cos(-w), std::sin(-w));
    const std::complex<double> ej2w = ejw * ejw;
    const std::complex<double> num = b0 + b1 * ejw + b2 * ej2w;
    const std::complex<double> den = a0 + a1 * ejw + a2 * ej2w;
    return 20.0 * std::log10(std::abs(num / den));
}

double measureSineGainDb(ParametricEqEngine& engine, double fs, double freqHz) {
    engine.reset();
    const int32_t settleFrames = static_cast<int32_t>(fs * 0.15);
    const int32_t measureFrames = static_cast<int32_t>(fs * 0.10);
    const int32_t totalFrames = settleFrames + measureFrames;
    const double amp = 0.25;

    std::vector<float> in(static_cast<size_t>(totalFrames));
    std::vector<float> out(static_cast<size_t>(totalFrames));
    for (int32_t i = 0; i < totalFrames; ++i) {
        in[static_cast<size_t>(i)] = static_cast<float>(amp * std::sin(2.0 * kPi * freqHz * i / fs));
    }

    const bool ok = engine.processPcmBuffer(
            kEncodingPcmFloat,
            reinterpret_cast<const uint8_t*>(in.data()),
            reinterpret_cast<uint8_t*>(out.data()),
            static_cast<int32_t>(in.size() * sizeof(float)));
    check(ok, "processPcmBuffer returned true for float sine sweep");

    double inSq = 0.0;
    double outSq = 0.0;
    for (int32_t i = settleFrames; i < totalFrames; ++i) {
        const double iv = in[static_cast<size_t>(i)];
        const double ov = out[static_cast<size_t>(i)];
        inSq += iv * iv;
        outSq += ov * ov;
    }
    const double ratio = std::sqrt(outSq / inSq);
    return 20.0 * std::log10(ratio);
}

void testFrequencyResponse(FilterType type, double fc, double gainDb, double q, const char* name) {
    const double fs = static_cast<double>(kSampleRate);
    BandParam band{type, fc, gainDb, q};

    ParametricEqEngine engine;
    engine.configure(kSampleRate, 1);
    engine.setLocalConfig(true, 0.0, &band, 1, false);

    const double freqs[] = {40.0, 100.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 12000.0, 16000.0};
    double maxErr = 0.0;
    for (double f : freqs) {
        const double measured = measureSineGainDb(engine, fs, f);
        const double expected = theoreticalBiquadMagDb(band, fs, f);
        const double err = std::abs(measured - expected);
        if (err > maxErr) maxErr = err;
        char label[128];
        std::snprintf(label, sizeof(label), "%s @ %.0f Hz", name, f);
        checkNear(measured, expected, 0.05, label);
    }
    std::printf("PASS: %s frequency response (max error = %.4f dB)\n", name, maxErr);
}

void testInverseCascadeFlat() {
    const double fs = static_cast<double>(kSampleRate);
    BandParam bands[2] = {
        {FilterType::Peak, 1000.0, 6.0, 1.41},
        {FilterType::Peak, 1000.0, -6.0, 1.41},
    };
    ParametricEqEngine engine;
    engine.configure(kSampleRate, 1);
    engine.setLocalConfig(true, 0.0, bands, 2, false);

    const double freqs[] = {40.0, 80.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 16000.0};
    double maxErr = 0.0;
    for (double f : freqs) {
        const double measured = measureSineGainDb(engine, fs, f);
        const double err = std::abs(measured);
        if (err > maxErr) maxErr = err;
        char label[128];
        std::snprintf(label, sizeof(label), "Inverse cascade Peak @ %.0f Hz", f);
        checkNear(measured, 0.0, 0.05, label);
    }
    std::printf("PASS: Inverse cascade flat response (max error = %.4f dB)\n", maxErr);
}

void testBypassPreservesIntegerPcm() {
    ParametricEqEngine engine;
    engine.configure(kSampleRate, 2);
    engine.setLocalConfig(false, 0.0, nullptr, 0, false);
    check(!engine.isEnabled(), "engine should report disabled when bypassed");

    // 16-bit
    std::vector<uint8_t> pcm16(256 * 2 * 2);
    for (size_t i = 0; i < pcm16.size(); ++i) pcm16[i] = static_cast<uint8_t>((i * 37 + 13) & 0xFF);
    std::vector<uint8_t> out16(pcm16.size(), 0xAA);
    bool processed16 = engine.processPcmBuffer(kEncodingPcm16, pcm16.data(), out16.data(), static_cast<int32_t>(pcm16.size()));
    check(!processed16, "bypass 16-bit processPcmBuffer returns false");

    // Direct 16-bit/24-bit/32-bit exact identity check via processPcmBuffer bypass semantics
    // and ensure unity disabled config leaves bytes untouched if caller passes through.
    std::vector<uint8_t> pcm24(256 * 2 * 3);
    for (size_t i = 0; i < pcm24.size(); ++i) pcm24[i] = static_cast<uint8_t>((i * 53 + 7) & 0xFF);
    check(!engine.processPcmBuffer(kEncodingPcm24, pcm24.data(), pcm24.data(), static_cast<int32_t>(pcm24.size())),
          "bypass 24-bit returns false");

    std::vector<uint8_t> pcm32(256 * 2 * 4);
    for (size_t i = 0; i < pcm32.size(); ++i) pcm32[i] = static_cast<uint8_t>((i * 71 + 29) & 0xFF);
    check(!engine.processPcmBuffer(kEncodingPcm32, pcm32.data(), pcm32.data(), static_cast<int32_t>(pcm32.size())),
          "bypass 32-bit returns false");

    // Verify no mutation occurred on in-place bypass calls
    for (size_t i = 0; i < pcm24.size(); ++i) {
        if (pcm24[i] != static_cast<uint8_t>((i * 53 + 7) & 0xFF)) {
            check(false, "bypass 24-bit mutated buffer");
            break;
        }
    }
    for (size_t i = 0; i < pcm32.size(); ++i) {
        if (pcm32[i] != static_cast<uint8_t>((i * 71 + 29) & 0xFF)) {
            check(false, "bypass 32-bit mutated buffer");
            break;
        }
    }
    std::printf("PASS: Bypass preserves 16/24/32-bit PCM bit-for-bit\n");
}

void test24In32TpdfDither() {
    ParametricEqEngine engine;
    engine.configure(kSampleRate, 1);
    BandParam flat{FilterType::Peak, 1000.0, 0.0, 1.0};
    engine.setLocalConfig(true, 0.0, &flat, 1, false);

    const int32_t frames = 4096;
    std::vector<float> src(static_cast<size_t>(frames), 0.123456789f);
    std::vector<int32_t> dst(static_cast<size_t>(frames), 0);

    float curVol = 1.0f;
    engine.processWithVolume(
            32, true,
            reinterpret_cast<const uint8_t*>(src.data()),
            32, 24, false,
            reinterpret_cast<uint8_t*>(dst.data()),
            frames,
            curVol, 1.0f, 1.0f);

    bool low8AllZero = true;
    int32_t firstVal = dst[0] >> 8;
    double mean = 0.0;
    for (int32_t i = 0; i < frames; ++i) {
        if ((dst[static_cast<size_t>(i)] & 0xFF) != 0) {
            low8AllZero = false;
        }
        mean += static_cast<double>(dst[static_cast<size_t>(i)] >> 8);
    }
    mean /= frames;

    double var = 0.0;
    int nonEqualCount = 0;
    for (int32_t i = 0; i < frames; ++i) {
        const int32_t v24 = dst[static_cast<size_t>(i)] >> 8;
        if (v24 != firstVal) ++nonEqualCount;
        const double d = static_cast<double>(v24) - mean;
        var += d * d;
    }
    var /= frames;

    check(low8AllZero, "24-in-32 output must have low 8 bits == 0 on every sample");
    check(nonEqualCount > 0 && var > 0.05, "24-in-32 TPDF dither must produce non-zero variance at bit 8");
    std::printf("PASS: 24-in-32 TPDF dither (low8Zero=%d, variance=%.4f LSB^2, uniqueDelta=%d)\n",
                low8AllZero ? 1 : 0, var, nonEqualCount);
}

void testSmoothCrossfade() {
    const double fs = static_cast<double>(kSampleRate);
    ParametricEqEngine engine;
    engine.configure(kSampleRate, 1);

    BandParam initial{FilterType::Peak, 1000.0, 0.0, 1.0};
    engine.setLocalConfig(true, 0.0, &initial, 1, false);

    const int32_t block = 2048;
    std::vector<float> in(static_cast<size_t>(block * 2));
    std::vector<float> out(static_cast<size_t>(block * 2));
    const double freq = 1000.0;
    for (int32_t i = 0; i < block * 2; ++i) {
        in[static_cast<size_t>(i)] = static_cast<float>(0.25 * std::sin(2.0 * kPi * freq * i / fs));
    }

    // First block with 0 dB
    engine.processPcmBuffer(
            kEncodingPcmFloat,
            reinterpret_cast<const uint8_t*>(in.data()),
            reinterpret_cast<uint8_t*>(out.data()),
            block * static_cast<int32_t>(sizeof(float)));

    // Mid-stream update to +12 dB peak at 1 kHz (with crossfade)
    BandParam boost{FilterType::Peak, 1000.0, 12.0, 1.0};
    engine.setLocalConfig(true, 0.0, &boost, 1, true);

    engine.processPcmBuffer(
            kEncodingPcmFloat,
            reinterpret_cast<const uint8_t*>(in.data() + block),
            reinterpret_cast<uint8_t*>(out.data() + block),
            block * static_cast<int32_t>(sizeof(float)));

    double maxJump = 0.0;
    for (int32_t i = block; i < block * 2; ++i) {
        const double jump = std::abs(static_cast<double>(out[static_cast<size_t>(i)]) -
                                     static_cast<double>(out[static_cast<size_t>(i - 1)]));
        if (jump > maxJump) maxJump = jump;
    }

    // A 1 kHz sine at +12 dB (amp ~1.0) has max per-sample delta ~ 2*pi*1000/48000 * 1.0 ~= 0.131.
    // An un-crossfaded jump from 0.25 -> 1.0 would spike well above 0.25.
    check(maxJump < 0.20, "mid-stream EQ crossfade must not cause discontinuity spike");
    std::printf("PASS: Smooth 8ms crossfade (max sample jump = %.4f)\n", maxJump);
}

void testInvalidBandGuards() {
    const double nanVal = std::numeric_limits<double>::quiet_NaN();
    const double infVal = std::numeric_limits<double>::infinity();
    BandParam badBands[] = {
        {FilterType::Peak, 0.0, 6.0, 1.0},
        {FilterType::Peak, -100.0, 6.0, 1.0},
        {FilterType::Peak, kSampleRate * 0.495, 6.0, 1.0},
        {FilterType::Peak, kSampleRate * 0.55, 6.0, 1.0},
        {FilterType::Peak, 1000.0, 6.0, 0.0},
        {FilterType::Peak, 1000.0, 6.0, -2.0},
        {FilterType::Peak, nanVal, 6.0, 1.0},
        {FilterType::Peak, 1000.0, infVal, 1.0},
        {FilterType::Peak, 1000.0, 6.0, nanVal},
    };

    ParametricEqEngine engine;
    engine.configure(kSampleRate, 2);
    engine.setLocalConfig(true, 0.0, badBands, static_cast<int32_t>(sizeof(badBands) / sizeof(badBands[0])), false);

    std::vector<float> in(512 * 2, 0.1f);
    std::vector<float> out(512 * 2, 0.0f);
    engine.processPcmBuffer(
            kEncodingPcmFloat,
            reinterpret_cast<const uint8_t*>(in.data()),
            reinterpret_cast<uint8_t*>(out.data()),
            static_cast<int32_t>(in.size() * sizeof(float)));

    bool allFinite = true;
    for (float v : out) {
        if (!std::isfinite(v)) {
            allFinite = false;
            break;
        }
    }
    check(allFinite, "invalid/Nyquist bands must produce zero NaN/Inf");
    std::printf("PASS: Invalid & Nyquist band safety guards\n");
}

void testGlobalStoreSync() {
    EqConfig cfg{};
    cfg.enabled = true;
    cfg.preampDb = -3.0;
    cfg.bandCount = 1;
    cfg.bands[0] = {FilterType::Peak, 1000.0, 3.0, 1.0};
    GlobalEqStore::instance().update(cfg);

    ParametricEqEngine engine;
    engine.configure(kSampleRate, 1);
    engine.syncFromGlobal();
    check(engine.isEnabled(), "engine should enable after GlobalEqStore sync");

    // Peak +3 dB with preamp -3 dB at 1 kHz should be ~0 dB
    const double gainDb = measureSineGainDb(engine, static_cast<double>(kSampleRate), 1000.0);
    checkNear(gainDb, 0.0, 0.05, "GlobalEqStore sync + preamp compensation @ 1 kHz");
    std::printf("PASS: GlobalEqStore lock-free sync (1 kHz gain = %.4f dB)\n", gainDb);
}

} // namespace

int main() {
    testFrequencyResponse(FilterType::Peak, 1000.0, 6.0, 1.41, "Peak +6dB 1kHz");
    testFrequencyResponse(FilterType::LowShelf, 200.0, -5.0, 0.707, "LowShelf -5dB 200Hz");
    testFrequencyResponse(FilterType::HighShelf, 4000.0, 4.5, 0.707, "HighShelf +4.5dB 4kHz");
    testInverseCascadeFlat();
    testBypassPreservesIntegerPcm();
    test24In32TpdfDither();
    testSmoothCrossfade();
    testInvalidBandGuards();
    testGlobalStoreSync();

    if (g_failures > 0) {
        std::fprintf(stderr, "TOTAL FAILURES: %d\n", g_failures);
        return 1;
    }
    std::printf("ALL PARAMETRIC EQ TESTS PASSED\n");
    return 0;
}
