// On-device smoke test for the natural voice: dlopen libptts_ffi.so exactly
// like native/jni/phonon_jni.cpp does, load a checkpoint folder, synthesise
// one sentence and report timing. Build + run: native/phonon/smoke-test.sh
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include "ptts.h"

static size_t g_samples = 0;
static double g_peak = 0;

static bool on_audio(const float *pcm, size_t n, void *user) {
    (void)user;
    for (size_t i = 0; i < n; ++i) {
        double a = pcm[i] < 0 ? -pcm[i] : pcm[i];
        if (a > g_peak) g_peak = a;
    }
    g_samples += n;
    return true;
}

int main(int argc, char **argv) {
    const char *dir = argc > 1 ? argv[1] : "/data/local/tmp/phonon";
    setenv("RAYON_NUM_THREADS", "2", 0);
    void *lib = dlopen("libptts_ffi.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) { printf("dlopen failed: %s\n", dlerror()); return 1; }
    PttsHandle *(*p_new)(const char *, uint32_t, const char *) = dlsym(lib, "ptts_new");
    bool (*p_speak)(PttsHandle *, const char *, PttsFrameFn, void *, PttsResult *) = dlsym(lib, "ptts_speak");
    bool (*p_voice)(PttsHandle *, const char *) = dlsym(lib, "ptts_set_voice");
    const char *(*p_err)(const PttsHandle *) = dlsym(lib, "ptts_last_error");
    void (*p_free)(PttsHandle *) = dlsym(lib, "ptts_free");
    if (!p_new || !p_speak || !p_voice || !p_err || !p_free) { printf("missing symbol\n"); return 1; }

    PttsHandle *h = p_new(dir, PTTS_UNIT_CPU, "en");
    if (!h) { printf("ptts_new failed: %s\n", p_err(NULL)); return 1; }
    printf("set_voice(default) = %d\n", p_voice(h, "default"));
    PttsResult r = {0};
    bool ok = p_speak(h, "Hi, I'm Bonsai. It's 9:41 and I run entirely on this phone.", on_audio, NULL, &r);
    if (!ok) { printf("ptts_speak failed: %s\n", p_err(h)); return 1; }
    printf("ok frames=%u samples=%zu (%.2fs audio) peak=%.3f ttfa=%.1fms total=%.1fms rtf=%.1fx\n",
           r.frames, g_samples, g_samples / 24000.0, g_peak, r.ttfa_ms, r.total_ms,
           (g_samples / 24000.0) / (r.total_ms / 1000.0));
    p_free(h);
    return 0;
}
