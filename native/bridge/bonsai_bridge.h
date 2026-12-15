/* bonsai_bridge.h — narrow C ABI over llama.cpp used by both the Android JNI
 * wrapper and the iOS Kotlin/Native cinterop. Keep this surface stable: the
 * PrismML fork (branch `prism`) exposes the same llama.cpp public C API, so
 * upgrading from stock to the fork is a rebuild, not a code change. */
#ifndef BONSAI_BRIDGE_H
#define BONSAI_BRIDGE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct bonsai_gen_params {
    float temp;
    float top_p;
    int32_t top_k;
    float min_p;
    float presence_penalty;
    float repeat_penalty;
    int32_t repeat_last_n;
    int32_t max_tokens;
    const char *const *stop_tags; /* array of NUL-terminated UTF-8 strings */
    int32_t stop_tag_count;
} bonsai_gen_params;

/* Emitted with complete UTF-8 batches (~8 tokens or 25 ms). */
typedef void (*bonsai_batch_cb)(void *user, const char *utf8, int32_t len);

/* Load a GGUF model. Returns a session handle (>0) or 0 on failure
 * (see bonsai_last_error). n_ctx uses a ladder: n_ctx, n_ctx/2, n_ctx/4. */
int64_t bonsai_load(const char *model_path, int32_t n_ctx, int32_t n_gpu_layers,
                    int32_t flash_attn, int32_t kv_q8);

void bonsai_unload(int64_t handle);

/* Render the model's embedded chat template for a message list.
 * Returns a malloc'ed string (free with bonsai_free_string) or NULL. */
char *bonsai_apply_template(int64_t handle, const char *const *roles,
                            const char *const *contents, int32_t n,
                            int32_t add_gen_prompt);

void bonsai_free_string(char *s);

/* Synchronous generation on the calling thread. Returns number of tokens
 * generated, or -1 on error. Aborts promptly when bonsai_cancel is called.
 * Implements KV reuse: if `prompt` extends the previously evaluated prompt
 * only the new suffix is decoded. */
int32_t bonsai_generate(int64_t handle, const char *prompt,
                        const bonsai_gen_params *params, bonsai_batch_cb on_batch,
                        void *user);

void bonsai_cancel(int64_t handle);

/* Thread-local last error message; never NULL. */
const char *bonsai_last_error(void);

#ifdef __cplusplus
}
#endif

#endif /* BONSAI_BRIDGE_H */
