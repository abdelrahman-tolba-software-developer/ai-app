/* bonsai_bridge.cpp — implementation of the narrow C ABI over llama.cpp.
 *
 * Compiled once per platform:
 *   Android: static lib linked into libbonsai.so (see ../jni/llama_jni.cpp)
 *   iOS:     static lib packed into the xcframework built by ../ios/*.sh
 *
 * The PrismML llama.cpp fork (branch `prism`) keeps this public C API intact,
 * so switching stock -> fork (PQ2_0 + MTP support) is a submodule pin +
 * rebuild, not a change here.
 *
 * Stop tags: generation stops when a stop tag appears in the decoded text,
 * but partial tag text may already have been emitted. The Kotlin layer trims
 * accumulated text at the delimiter — do not "fix" this in C++. */
#include "bonsai_bridge.h"
#include "llama.h"
#include "ggml.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <mutex>
#include <string>
#include <vector>

#pragma GCC diagnostic ignored "-Wdeprecated-declarations"

namespace {

thread_local std::string g_last_error;

void set_error(const std::string & msg) {
    g_last_error = msg;
}

struct Session {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    std::atomic<bool> cancel{false};
    std::mutex mu;

    /* Exact token list currently resident in the KV cache, in decode order.
     * Enables prefix reuse across turns: if the next prompt tokenizes to a
     * sequence starting with kv_tokens, only the suffix is decoded. */
    std::vector<llama_token> kv_tokens;

    ~Session() {
        if (ctx) {
            llama_free(ctx);
        }
        if (model) {
            llama_model_free(model);
        }
    }
};

Session * as_session(int64_t h) {
    return reinterpret_cast<Session *>(h);
}

/* Length of the longest prefix of `s` ending on a complete UTF-8 boundary. */
size_t complete_utf8_len(const std::string & s) {
    size_t i = s.size();
    for (size_t back = 0; back < 4 && i > 0; ++back, --i) {
        unsigned char c = static_cast<unsigned char>(s[i - 1]);
        if ((c & 0x80) == 0) {           /* ASCII: always complete */
            return i;
        }
        if ((c & 0xC0) == 0xC0) {        /* lead byte */
            const int need = c >= 0xF0 ? 4 : c >= 0xE0 ? 3 : 2;
            const size_t have = s.size() - i;
            return have >= static_cast<size_t>(need) ? s.size() : i - 1;
        }
        /* continuation byte: keep walking back */
    }
    return s.size();
}

/* Render the embedded chat template. llama_chat_apply_template does not run
 * a jinja engine — it supports a predefined list only — so fall back to a
 * ChatML-style rendering for unsupported templates. */
std::string apply_chat_template(Session * s, const char *const * roles,
                                const char *const * contents, int32_t n,
                                bool add_gen_prompt) {
    std::vector<llama_chat_message> msgs(static_cast<size_t>(n));
    size_t total_chars = 0;
    for (int32_t i = 0; i < n; ++i) {
        msgs[static_cast<size_t>(i)] = {roles[i], contents[i]};
        total_chars += strlen(roles[i]) + strlen(contents[i]);
    }

    const char * tmpl = llama_model_chat_template(s->model, nullptr);
    if (tmpl) {
        /* res is the FULL rendered length even when the buffer was too small —
         * llama_chat_apply_template() strncpy()s without null-terminating on
         * truncation, so resizing straight to res would pad with NULs and hand
         * the model a prompt missing its trailing generation marker. Retry
         * bigger instead. A negative res means the template is not one of the
         * supported builtins, which is what the manual fallback below is for. */
        std::string buf(2 * total_chars + 512, '\0');
        for (int retry = 0; retry < 2; ++retry) {
            const int32_t res = llama_chat_apply_template(
                tmpl, msgs.data(), msgs.size(), add_gen_prompt, buf.data(),
                static_cast<int32_t>(buf.size()));
            if (res < 0) {
                break;
            }
            if (static_cast<size_t>(res) <= buf.size()) {
                buf.resize(static_cast<size_t>(res));
                return buf;
            }
            buf.assign(static_cast<size_t>(res) + 1, '\0');
        }
    }

    std::string out;
    for (int32_t i = 0; i < n; ++i) {
        out += roles[i];
        out += '\n';
        out += contents[i];
        out += '\n';
    }
    if (add_gen_prompt) {
        out += "assistant\n";
    }
    return out;
}

bool contains_stop_tag(const std::string & text,
                       const bonsai_gen_params * params) {
    for (int32_t i = 0; i < params->stop_tag_count; ++i) {
        if (text.find(params->stop_tags[i]) != std::string::npos) {
            return true;
        }
    }
    return false;
}

}  // namespace

extern "C" {

int64_t bonsai_load(const char * model_path, int32_t n_ctx,
                    int32_t n_gpu_layers, int32_t flash_attn, int32_t kv_q8) {
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = n_gpu_layers;

    llama_model * model = llama_model_load_from_file(model_path, mparams);
    if (!model) {
        set_error(std::string("failed to load model: ") + model_path);
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(n_ctx);
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    cparams.flash_attn_type =
        flash_attn ? LLAMA_FLASH_ATTN_TYPE_ENABLED : LLAMA_FLASH_ATTN_TYPE_DISABLED;
    if (kv_q8) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }

    Session * s = new Session();
    s->model = model;
    s->vocab = llama_model_get_vocab(model);

    /* context-size ladder on allocation failure: n_ctx, n_ctx/2, n_ctx/4 */
    for (int32_t try_ctx = n_ctx; try_ctx >= 2048; try_ctx /= 2) {
        cparams.n_ctx = static_cast<uint32_t>(try_ctx);
        s->ctx = llama_init_from_model(model, cparams);
        if (s->ctx) {
            return reinterpret_cast<int64_t>(s);
        }
    }
    delete s;
    set_error("failed to create llama_context (n_ctx ladder exhausted)");
    return 0;
}

void bonsai_unload(int64_t handle) {
    if (handle != 0) {
        delete as_session(handle);
    }
}

char * bonsai_apply_template(int64_t handle, const char *const * roles,
                             const char *const * contents, int32_t n,
                             int32_t add_gen_prompt) {
    if (handle == 0) {
        set_error("apply_template: invalid handle");
        return nullptr;
    }
    Session * s = as_session(handle);
    std::lock_guard<std::mutex> lock(s->mu);
    const std::string out =
        apply_chat_template(s, roles, contents, n, add_gen_prompt != 0);
    char * dup = static_cast<char *>(malloc(out.size() + 1));
    if (dup) {
        memcpy(dup, out.data(), out.size() + 1);
    }
    return dup;
}

void bonsai_free_string(char * str) {
    free(str);
}

void bonsai_cancel(int64_t handle) {
    if (handle != 0) {
        as_session(handle)->cancel.store(true);
    }
}

const char * bonsai_last_error(void) {
    return g_last_error.c_str();
}

int32_t bonsai_generate(int64_t handle, const char * prompt,
                        const bonsai_gen_params * params,
                        bonsai_batch_cb on_batch, void * user) {
    if (handle == 0 || !params || !on_batch) {
        set_error("generate: invalid arguments");
        return -1;
    }
    Session * s = as_session(handle);
    std::lock_guard<std::mutex> lock(s->mu);
    s->cancel.store(false);

    const uint32_t ctx_size = llama_n_ctx(s->ctx);

    /* tokenize the full prompt (sizing pass then fill pass).
     *
     * llama.cpp's sizing convention is NEGATIVE = the capacity you should have
     * passed: llama_vocab::tokenize() returns `-res.size()` whenever
     * n_tokens_max is smaller than the result, so a (nullptr, 0) probe comes
     * back negative for *every* non-empty prompt. Treating that as a failure
     * made every generation die here before a single token was decoded. */
    const int32_t text_len = static_cast<int32_t>(strlen(prompt));
    int32_t cap = llama_tokenize(s->vocab, prompt, text_len, nullptr, 0,
                                 /*add_special=*/true,
                                 /*parse_special=*/true);
    if (cap == std::numeric_limits<int32_t>::min()) {
        set_error("prompt too large to tokenize");
        return -1;
    }
    if (cap < 0) {
        cap = -cap; // the required capacity, not an error
    }
    if (cap == 0) {
        set_error("tokenization produced no tokens");
        return -1;
    }
    std::vector<llama_token> tokens(static_cast<size_t>(cap));
    const int32_t n_tokens = llama_tokenize(s->vocab, prompt, text_len,
                                           tokens.data(), cap, /*add_special=*/true,
                                           /*parse_special=*/true);
    if (n_tokens < 0) {
        set_error("tokenization failed");
        return -1;
    }
    tokens.resize(static_cast<size_t>(n_tokens));

    if (static_cast<uint32_t>(n_tokens) >= ctx_size) {
        set_error("prompt longer than context window");
        return -1;
    }

    /* exact KV prefix reuse */
    int32_t skip = 0;
    if (s->kv_tokens.size() <= tokens.size() &&
        std::equal(s->kv_tokens.begin(), s->kv_tokens.end(), tokens.begin())) {
        skip = static_cast<int32_t>(s->kv_tokens.size());
    } else {
        llama_memory_seq_rm(llama_get_memory(s->ctx), 0, 0, -1);
        s->kv_tokens.clear();
    }

    /* prefill remaining prompt tokens */
    for (int32_t pos = skip; pos < n_tokens;) {
        if (s->cancel.load()) {
            return -1;
        }
        const int32_t chunk = std::min(n_tokens - pos, 512);
        llama_batch batch = llama_batch_get_one(tokens.data() + pos, chunk);
        if (llama_decode(s->ctx, batch) != 0) {
            set_error("llama_decode failed (prompt prefill)");
            return -1;
        }
        s->kv_tokens.insert(s->kv_tokens.end(), tokens.begin() + pos,
                            tokens.begin() + pos + chunk);
        pos += chunk;
    }

    /* sampler chain (reference sampling for Bonsai: temp 1.0, top-p 0.95,
     * top-k 20, min-p 0, presence 1.0, repeat 1.0, repeat-last-n 64) */
    llama_sampler * chain =
        llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(chain,
                            llama_sampler_init_penalties(
                                llama_vocab_n_tokens(s->vocab),
                                params->repeat_last_n, params->repeat_penalty,
                                /*freq=*/0.0f, params->presence_penalty));
    if (params->temp > 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_top_k(params->top_k));
        llama_sampler_chain_add(chain,
                                llama_sampler_init_top_p(params->top_p, 1));
        llama_sampler_chain_add(chain,
                                llama_sampler_init_min_p(params->min_p, 1));
        llama_sampler_chain_add(chain, llama_sampler_init_temp(params->temp));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(0));
    } else {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    }

    std::string pending;   /* bytes decoded but not yet flushed */
    std::string response;  /* all text generated by this call */
    int32_t generated = 0;

    const auto t0 = std::chrono::steady_clock::now();
    auto last_batch = t0;
    int32_t tokens_since_batch = 0;

    auto flush = [&](bool force) {
        size_t n = force ? pending.size() : complete_utf8_len(pending);
        if (n == 0) {
            return;
        }
        on_batch(user, pending.data(), static_cast<int32_t>(n));
        pending.erase(0, n);
    };

    bool done = false;
    while (!done && generated < params->max_tokens) {
        if (s->cancel.load()) {
            flush(true);
            break;
        }

        llama_token id = llama_sampler_sample(chain, s->ctx, -1);

        llama_batch one = llama_batch_get_one(&id, 1);
        if (llama_decode(s->ctx, one) != 0) {
            set_error("llama_decode failed (generation)");
            llama_sampler_free(chain);
            return -1;
        }
        s->kv_tokens.push_back(id);
        generated++;

        if (llama_vocab_is_eog(s->vocab, id)) {
            break;
        }

        /* Same -required convention as llama_tokenize: a negative here means the
         * piece did not fit, not that the token is empty. Skipping it would
         * silently drop multi-byte/long special tokens from the answer. */
        std::string piece_text;
        {
            char stack_buf[256];
            int32_t plen = llama_token_to_piece(
                s->vocab, id, stack_buf, static_cast<int32_t>(sizeof(stack_buf)),
                /*lstrip=*/0, /*special=*/true);
            if (plen < 0) {
                std::vector<char> heap(static_cast<size_t>(-plen));
                plen = llama_token_to_piece(s->vocab, id, heap.data(),
                                            static_cast<int32_t>(heap.size()), 0,
                                            true);
                if (plen > 0) {
                    piece_text.assign(heap.data(), static_cast<size_t>(plen));
                }
            } else if (plen > 0) {
                piece_text.assign(stack_buf, static_cast<size_t>(plen));
            }
        }
        if (!piece_text.empty()) {
            pending.append(piece_text);
            response.append(piece_text);
            if (contains_stop_tag(response, params)) {
                done = true;
            }
        }

        tokens_since_batch++;
        const auto now = std::chrono::steady_clock::now();
        const bool time_due =
            std::chrono::duration_cast<std::chrono::milliseconds>(now -
                                                                  last_batch)
                .count() >= 25;
        if (tokens_since_batch >= 8 || time_due) {
            flush(false);
            tokens_since_batch = 0;
            last_batch = now;
        }
    }
    flush(true);
    llama_sampler_free(chain);
    return generated;
}

}  // extern "C"
