#include <jni.h>
#include <oboe/Oboe.h>
#include <android/log.h>
#include <vector>
#include <atomic>
#include <algorithm>
#include <cmath>
#include <mutex>

#define LOG_TAG "KaraokeAudioEngine"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

class KaraokeEngine : public oboe::AudioStreamCallback {
public:
    KaraokeEngine() {
        maxDelaySamples_ = sampleRate_ * 2;
        delayBuffer_.assign(maxDelaySamples_, 0.0f);
    }

    bool start() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        if (isRunning_.load()) return true;

        oboe::AudioStreamBuilder inBuilder;
        inBuilder.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setInputPreset(oboe::InputPreset::VoiceRecognition);

        oboe::Result result = inBuilder.openStream(recordingStream_);
        if (result != oboe::Result::OK) {
            LOGE("Gagal membuka input stream: %s", oboe::convertToText(result));
            return false;
        }

        sampleRate_ = recordingStream_->getSampleRate() > 0 ? recordingStream_->getSampleRate() : 48000;
        maxDelaySamples_ = sampleRate_ * 2;
        delayBuffer_.assign(maxDelaySamples_, 0.0f);
        writeIndex_ = 0;

        oboe::AudioStreamBuilder outBuilder;
        outBuilder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
            ->setSharingMode(oboe::SharingMode::Exclusive)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setSampleRate(sampleRate_)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setCallback(this);

        result = outBuilder.openStream(playStream_);
        if (result != oboe::Result::OK) {
            LOGE("Gagal membuka output stream: %s", oboe::convertToText(result));
            recordingStream_->close();
            recordingStream_.reset();
            return false;
        }

        if (recordingStream_->requestStart() != oboe::Result::OK) {
            stopInternal();
            return false;
        }

        if (playStream_->requestStart() != oboe::Result::OK) {
            stopInternal();
            return false;
        }

        isRunning_.store(true);
        return true;
    }

    void stop() {
        std::lock_guard<std::mutex> lock(streamMutex_);
        stopInternal();
    }

    void setVolume(float gain) {
        volumeGain_.store(std::clamp(gain, 0.0f, 3.0f));
    }

    void setEchoMix(float mix) {
        echoMix_.store(std::clamp(mix, 0.0f, 1.0f));
    }

    void setEchoDelayMs(float delayMs) {
        float clampedMs = std::clamp(delayMs, 30.0f, 1200.0f);
        int samples = static_cast<int>((clampedMs / 1000.0f) * sampleRate_);
        delaySamples_.store(std::clamp(samples, 1, maxDelaySamples_ - 1));
    }

    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream *oboeStream,
        void *audioData,
        int32_t numFrames) override {

        auto *outputData = static_cast<float *>(audioData);
        if (!recordingStream_) {
            std::fill_n(outputData, numFrames, 0.0f);
            return oboe::DataCallbackResult::Continue;
        }

        if (inputBuffer_.size() < static_cast<size_t>(numFrames)) {
            inputBuffer_.resize(numFrames);
        }

        auto readResult = recordingStream_->read(inputBuffer_.data(), numFrames, 0);
        int32_t framesRead = readResult ? readResult.value() : 0;

        float gain = volumeGain_.load();
        float mix = echoMix_.load();
        int delay = delaySamples_.load();
        float feedback = 0.42f;

        for (int32_t i = 0; i < numFrames; ++i) {
            float dry = (i < framesRead) ? inputBuffer_[i] * gain : 0.0f;

            int readIndex = writeIndex_ - delay;
            if (readIndex < 0) {
                readIndex += maxDelaySamples_;
            }

            float delayedSample = delayBuffer_[readIndex];

            float nextDelayInput = dry + (delayedSample * feedback);
            delayBuffer_[writeIndex_] = std::clamp(nextDelayInput, -1.0f, 1.0f);

            writeIndex_++;
            if (writeIndex_ >= maxDelaySamples_) {
                writeIndex_ = 0;
            }

            float mixed = dry + (delayedSample * mix);
            outputData[i] = std::tanh(mixed);
        }

        return oboe::DataCallbackResult::Continue;
    }

private:
    void stopInternal() {
        isRunning_.store(false);
        if (playStream_) {
            playStream_->requestStop();
            playStream_->close();
            playStream_.reset();
        }
        if (recordingStream_) {
            recordingStream_->requestStop();
            recordingStream_->close();
            recordingStream_.reset();
        }
        std::fill(delayBuffer_.begin(), delayBuffer_.end(), 0.0f);
    }

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> recordingStream_;
    std::shared_ptr<oboe::AudioStream> playStream_;
    std::vector<float> inputBuffer_;
    std::vector<float> delayBuffer_;

    std::atomic<bool> isRunning_{false};
    std::atomic<float> volumeGain_{1.0f};
    std::atomic<float> echoMix_{0.35f};
    std::atomic<int> delaySamples_{8640};
    int maxDelaySamples_{96000};
    int writeIndex_{0};
    int sampleRate_{48000};
};

static KaraokeEngine *getEngine() {
    static KaraokeEngine engine;
    return &engine;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_karaoke_mic_MainActivity_nativeStartAudio(JNIEnv *, jobject) {
    return getEngine()->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_karaoke_mic_MainActivity_nativeStopAudio(JNIEnv *, jobject) {
    getEngine()->stop();
}

JNIEXPORT void JNICALL
Java_com_karaoke_mic_MainActivity_nativeSetVolume(JNIEnv *, jobject, jfloat gain) {
    getEngine()->setVolume(gain);
}

JNIEXPORT void JNICALL
Java_com_karaoke_mic_MainActivity_nativeSetEchoMix(JNIEnv *, jobject, jfloat mix) {
    getEngine()->setEchoMix(mix);
}

JNIEXPORT void JNICALL
Java_com_karaoke_mic_MainActivity_nativeSetEchoDelayMs(JNIEnv *, jobject, jfloat delayMs) {
    getEngine()->setEchoDelayMs(delayMs);
}

}
