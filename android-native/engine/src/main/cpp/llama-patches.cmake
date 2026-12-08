# BOAR's patches to the pinned llama.cpp, applied at build time to copies in the build folder: the submodule's own
# files are never changed, and nothing is committed inside it. Include this after add_subdirectory(${LLAMA_SRC} ...).
# Each patch stops the build when its anchor text is gone (a submodule bump): check whether upstream fixed it, then
# update or drop the patch.

# No patch is active since the Dec 8 2026 bump (llama.cpp aa16847d7).
# Patch 1 (c3f31157, Dec 2026: a pooled embeddings context gets no logits buffer) was dropped: upstream's
# output_reserve now sets has_logits = !cparams.embeddings || graph_has_logits. Measured on the host build after a
# 512-token text with granite r2: ~205 MB more RSS (the patched pin: ~194 MB; unpatched before: ~564 MB).
