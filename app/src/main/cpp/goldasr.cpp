#include <jni.h>
#include <whisper.h>
#include <algorithm>
#include <memory>
#include <string>
#include <vector>

namespace {
struct State {
    whisper_context * ctx = nullptr;
    whisper_vad_context * vad = nullptr;
    jobject stop = nullptr;
    JNIEnv * env = nullptr;
    jmethodID isStopped = nullptr;
    ~State() {
        if (vad) whisper_vad_free(vad);
        if (ctx) whisper_free(ctx);
    }
};
bool abortRun(void * data) {
    auto & s = *static_cast<State *>(data);
    if (!s.stop || !s.isStopped) return false;
    const auto cancelled = s.env->CallBooleanMethod(s.stop, s.isStopped);
    return cancelled || s.env->ExceptionCheck();
}
std::string str(JNIEnv *env, jstring value) {
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
// Decode standard UTF-8 through the JVM, including non-BMP characters.
jstring text(JNIEnv *env, const char * data) {
    auto bytes = env->NewByteArray(static_cast<jsize>(std::char_traits<char>::length(data)));
    if (!bytes) return nullptr;
    env->SetByteArrayRegion(bytes, 0, env->GetArrayLength(bytes),
                            reinterpret_cast<const jbyte *>(data));
    auto cls = env->FindClass("java/lang/String");
    auto ct = env->GetMethodID(cls, "<init>", "([BLjava/lang/String;)V");
    auto enc = env->NewStringUTF("UTF-8");
    auto result = static_cast<jstring>(env->NewObject(cls, ct, bytes, enc));
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(enc);
    env->DeleteLocalRef(cls);
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_org_schabi_newpipe_player_ui_GoldOfflineAsr_create(JNIEnv *env, jclass,
        jstring model, jstring vadModel) {
    auto s = std::make_unique<State>();
    auto cfg = whisper_context_default_params();
    cfg.use_gpu = false;
    s->ctx = whisper_init_from_file_with_params(str(env, model).c_str(), cfg);
    if (!s->ctx) return 0;
    auto vc = whisper_vad_default_context_params();
    vc.n_threads = 2;
    vc.use_gpu = false;
    s->vad = whisper_vad_init_from_file_with_params(str(env, vadModel).c_str(), vc);
    if (!s->vad) return 0;
    return reinterpret_cast<jlong>(s.release());
}

extern "C" JNIEXPORT void JNICALL
Java_org_schabi_newpipe_player_ui_GoldOfflineAsr_destroy(JNIEnv *, jclass, jlong address) {
    delete reinterpret_cast<State *>(address);
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_org_schabi_newpipe_player_ui_GoldOfflineAsr_transcribe(JNIEnv *env, jclass,
        jlong address, jfloatArray pcm, jobject stop, jstring suppliedLanguage) {
    if (!address || !pcm || !stop) return nullptr;
    auto & s = *reinterpret_cast<State *>(address);
    s.stop = stop;
    s.env = env;
    auto stopType = env->FindClass("java/util/function/BooleanSupplier");
    s.isStopped = env->GetMethodID(stopType, "getAsBoolean", "()Z");
    env->DeleteLocalRef(stopType);
    if (!s.isStopped || abortRun(&s)) return nullptr;
    const int size = env->GetArrayLength(pcm);
    if (size <= 0 || size > 16000 * 30) return nullptr;
    auto cls = env->FindClass("java/lang/String");
    std::vector<float> audio(size);
    env->GetFloatArrayRegion(pcm, 0, size, audio.data());
    if (env->ExceptionCheck()) return nullptr;
    auto vp = whisper_vad_default_params();
    vp.threshold = .45f;
    vp.min_speech_duration_ms = 150;
    vp.min_silence_duration_ms = 250;
    vp.speech_pad_ms = 150;
    auto * speech = whisper_vad_segments_from_samples(s.vad, vp, audio.data(), size);
    if (!speech) return nullptr;
    const int voiced = whisper_vad_segments_n_segments(speech);
    whisper_vad_free_segments(speech);
    if (!voiced) return env->NewObjectArray(0, cls, nullptr);
    if (abortRun(&s)) return nullptr;

    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const auto lang = str(env, suppliedLanguage);
    params.language = lang.empty() ? "auto" : lang.c_str();
    params.translate = false;
    params.no_context = true;
    params.n_threads = 2;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.abort_callback = abortRun;
    params.abort_callback_user_data = &s;
    params.no_speech_thold = .55f;
    if (whisper_full(s.ctx, params, audio.data(), size) != 0 || abortRun(&s)) return nullptr;

    const int count = whisper_full_n_segments(s.ctx);
    const char * detected = whisper_lang_str(whisper_full_lang_id(s.ctx));
    auto output = env->NewObjectArray(1 + count * 3, cls, nullptr);
    if (!output) return nullptr;
    auto langText = env->NewStringUTF(detected ? detected : "");
    env->SetObjectArrayElement(output, 0, langText);
    env->DeleteLocalRef(langText);
    for (int i = 0; i < count; ++i) {
        auto a = env->NewStringUTF(std::to_string(10 * whisper_full_get_segment_t0(s.ctx, i)).c_str());
        auto b = env->NewStringUTF(std::to_string(10 * whisper_full_get_segment_t1(s.ctx, i)).c_str());
        auto content = text(env, whisper_full_get_segment_text(s.ctx, i));
        env->SetObjectArrayElement(output, i * 3 + 1, a);
        env->SetObjectArrayElement(output, i * 3 + 2, b);
        env->SetObjectArrayElement(output, i * 3 + 3, content);
        env->DeleteLocalRef(a);
        env->DeleteLocalRef(b);
        env->DeleteLocalRef(content);
    }
    return output;
}
