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

SAM_API int sam_version(void) {
#ifdef SAM_VISTA
    return 3;
#else
    return 2;
#endif
}

// ---------------------------------------------------------------- la vista (4.96): il file mmproj, con mtmd
#ifdef SAM_VISTA
#include "mtmd.h"
#include "mtmd-helper.h"
#include <atomic>
#include <algorithm>
#include <cmath>

SAM_API mtmd_context * sam_vista_load(llama_model * model, const char * mmproj, int n_threads, int max_tokens) {
    mtmd_helper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    mtmd_context_params p = mtmd_context_params_default();
    p.use_gpu = false; p.print_timings = false; p.warmup = false; p.n_threads = n_threads;
    if (max_tokens > 0) p.image_max_tokens = max_tokens;
    return mtmd_init_from_file(mmproj, model, p);
}
SAM_API void sam_vista_free(mtmd_context * v) { if (v) mtmd_free(v); }
SAM_API const char * sam_vista_segno(void) { return mtmd_default_marker(); }

// rimpicciolisce la foto (media dei punti coperti) finché non ha al massimo max_punti: una foto grande si guarda a riquadri,
// anche dieci, e su un telefono ognuno costa molti secondi
static mtmd_bitmap * sam_piccola(const mtmd_bitmap * b, int max_punti) {
    const long nx = mtmd_bitmap_get_nx(b), ny = mtmd_bitmap_get_ny(b);
    if (max_punti <= 0 || nx * ny <= max_punti || nx < 2 || ny < 2) return nullptr;
    const double k = std::sqrt((double) max_punti / ((double) nx * ny));
    const long w = std::max(1L, (long) (nx * k)), h = std::max(1L, (long) (ny * k));
    const unsigned char * d = mtmd_bitmap_get_data(b); std::vector<unsigned char> o((size_t) (w * h * 3));
    for (long y = 0; y < h; y++) { const long y0 = y * ny / h, y1 = std::max(y0 + 1, (y + 1) * ny / h);
        for (long x = 0; x < w; x++) { const long x0 = x * nx / w, x1 = std::max(x0 + 1, (x + 1) * nx / w); long r[3] = {0, 0, 0}, n = (y1 - y0) * (x1 - x0);
            for (long v = y0; v < y1; v++) for (long u = x0; u < x1; u++) for (int c = 0; c < 3; c++) r[c] += d[(v * nx + u) * 3 + c];
            for (int c = 0; c < 3; c++) o[(size_t) ((y * w + x) * 3 + c)] = (unsigned char) ((r[c] + n / 2) / n); } }
    return mtmd_bitmap_init((uint32_t) w, (uint32_t) h, o.data());
}

// legge il testo (con dentro il segno della foto) e la foto, da zero. Ritorna le posizioni usate, o un errore < 0:
// -1 foto illeggibile, -2 testo/foto non accettati, -3 troppo lungo per il contesto, -4 errore di calcolo, -5 fermato.
SAM_API int sam_vista_leggi(mtmd_context * v, llama_context * ctx, const char * testo, const unsigned char * foto, int n_foto, int n_batch, int riserva, int max_punti, const volatile int * ferma) try {
    auto w = mtmd_helper_bitmap_init_from_buf(v, foto, (size_t) n_foto, false, mtmd_helper_init_opt_default());
    if (!w.bitmap) return -1;
    mtmd::bitmap bmp(w.bitmap);
    if (mtmd_bitmap * p = sam_piccola(bmp.ptr.get(), max_punti)) bmp.ptr.reset(p);
    mtmd::input_chunks chunks(mtmd_input_chunks_init());
    mtmd_input_text t; t.text = testo; t.text_len = strlen(testo); t.add_special = true; t.parse_special = true;
    const mtmd_bitmap * bb[1] = { bmp.ptr.get() };
    if (mtmd_tokenize(v, chunks.ptr.get(), &t, bb, 1) != 0) return -2;
    if ((int) mtmd_helper_get_n_tokens(chunks.ptr.get()) + riserva >= (int) llama_n_ctx(ctx)) return -3;
    const size_t n = mtmd_input_chunks_size(chunks.ptr.get());
    // una parola che il cervello non conosce farebbe chiudere tutta l'app dentro llama.cpp: si controlla prima
    const int voc = llama_vocab_n_tokens(llama_model_get_vocab(llama_get_model(ctx)));
    for (size_t i = 0; i < n; i++) { const mtmd_input_chunk * c = mtmd_input_chunks_get(chunks.ptr.get(), i);
        if (mtmd_input_chunk_get_type(c) != MTMD_INPUT_CHUNK_TYPE_TEXT) continue;
        size_t m = 0; const llama_token * k = mtmd_input_chunk_get_tokens_text(c, &m);
        for (size_t j = 0; j < m; j++) if (k[j] < 0 || k[j] >= voc) return -2; }
    n_batch = std::min(n_batch, (int) llama_n_batch(ctx));
    llama_memory_clear(llama_get_memory(ctx), true);
    llama_pos past = 0;
    for (size_t i = 0; i < n; i++) {
        if (ferma && *ferma) return -5;
        if (mtmd_helper_eval_chunk_single(v, ctx, mtmd_input_chunks_get(chunks.ptr.get(), i), past, 0, n_batch, i == n - 1, &past) != 0) return ferma && *ferma ? -5 : -4;
    }
    return (int) past;
} catch (...) { return -4; }
#endif
