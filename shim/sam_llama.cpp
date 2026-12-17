// Ponte di SAM per PC: funzioni semplici (niente strutture passate per valore) sopra llama.cpp,
// così la parte Java/Kotlin non dipende dalla disposizione delle strutture di llama.h.
#include "llama.h"
#include <vector>
#include <cstring>

#ifdef _WIN32
#define SAM_API extern "C" __declspec(dllexport)
#else
#define SAM_API extern "C" __attribute__((visibility("default")))
#endif

SAM_API llama_model * sam_model_load(const char * path, int n_gpu_layers) {
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = n_gpu_layers;
    return llama_model_load_from_file(path, mp);
}

SAM_API llama_context * sam_context_new(llama_model * model, int n_ctx, int n_batch, int n_threads) {
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) n_ctx;
    cp.n_batch = (uint32_t) n_batch;
    cp.n_ubatch = (uint32_t) n_batch;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    return llama_init_from_model(model, cp);
}

SAM_API int sam_decode(llama_context * ctx, llama_token * tokens, int n) {
    return llama_decode(ctx, llama_batch_get_one(tokens, n));
}

SAM_API llama_sampler * sam_sampler_chain_new(int no_perf) {
    llama_sampler_chain_params p = llama_sampler_chain_default_params();
    p.no_perf = no_perf != 0;
    return llama_sampler_chain_init(p);
}

SAM_API llama_sampler * sam_sampler_penalties(llama_context * ctx, int last_n, float repeat, float freq, float present) {
    const llama_vocab * v = llama_model_get_vocab(llama_get_model(ctx));
    return llama_sampler_init_penalties(llama_vocab_n_tokens(v), last_n, repeat, freq, present);
}

SAM_API int sam_version(void) { return 2; }
