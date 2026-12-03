# BOAR's patches to the pinned llama.cpp, applied at build time to copies in the build folder: the submodule's own
# files are never changed, and nothing is committed inside it. Include this after add_subdirectory(${LLAMA_SRC} ...).
# Each patch stops the build when its anchor text is gone (a submodule bump): check whether upstream fixed it, then
# update or drop the patch.

# 1. A pooled embeddings context gets no logits buffer.
#    llama_context::output_reserve sizes the output buffer as n_vocab x outputs with has_logits always true, and in
#    embeddings mode every token is an output. A pooled embedding is read from embd_seq, never from logits, so the
#    buffer is zero-filled and never used: granite-embedding-97m-multilingual-r2 (180,000-token vocabulary) kept
#    ~352 MiB resident after one 512-token text (bge-small: ~60 MiB). Every logits copy is already guarded by
#    `logits.data`. A generation context (embeddings off) and pooling NONE keep their logits.
set(BOAR_LLAMA_CONTEXT_SRC ${LLAMA_SRC}/src/llama-context.cpp)
set(BOAR_LLAMA_CONTEXT_OUT ${CMAKE_CURRENT_BINARY_DIR}/boar-patched/llama-context.cpp)
file(READ ${BOAR_LLAMA_CONTEXT_SRC} BOAR_CTX)
set(BOAR_ANCHOR "    bool has_logits     = true;\n    bool has_embd       = cparams.embeddings;\n")
string(FIND "${BOAR_CTX}" "${BOAR_ANCHOR}" BOAR_AT)
if(BOAR_AT EQUAL -1)
    message(FATAL_ERROR "llama-patches.cmake: the has_logits anchor is not in ${BOAR_LLAMA_CONTEXT_SRC}; review patch 1")
endif()
string(REPLACE "${BOAR_ANCHOR}"
    "    // BOAR patch 1 (engine/src/main/cpp/llama-patches.cmake): a pooled embeddings context reads embd_seq, not logits.\n    bool has_logits     = !(cparams.embeddings && cparams.pooling_type != LLAMA_POOLING_TYPE_NONE);\n    bool has_embd       = cparams.embeddings;\n"
    BOAR_CTX "${BOAR_CTX}")
# Rewritten only when the text changes, so an unchanged build isn't recompiled.
set(BOAR_OLD "")
if(EXISTS ${BOAR_LLAMA_CONTEXT_OUT})
    file(READ ${BOAR_LLAMA_CONTEXT_OUT} BOAR_OLD)
endif()
if(NOT BOAR_OLD STREQUAL BOAR_CTX)
    file(WRITE ${BOAR_LLAMA_CONTEXT_OUT} "${BOAR_CTX}")
endif()
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${BOAR_LLAMA_CONTEXT_SRC})

get_target_property(BOAR_LLAMA_SOURCES llama SOURCES)
list(FIND BOAR_LLAMA_SOURCES llama-context.cpp BOAR_IDX)
if(BOAR_IDX EQUAL -1)
    message(FATAL_ERROR "llama-patches.cmake: llama-context.cpp is not a source of the llama target; review patch 1")
endif()
list(REMOVE_AT BOAR_LLAMA_SOURCES ${BOAR_IDX})
list(APPEND BOAR_LLAMA_SOURCES ${BOAR_LLAMA_CONTEXT_OUT})
set_property(TARGET llama PROPERTY SOURCES ${BOAR_LLAMA_SOURCES})
# Like the original (llama.cpp's src/CMakeLists.txt), the core source stays out of the target's unity batches.
set_source_files_properties(${BOAR_LLAMA_CONTEXT_OUT} TARGET_DIRECTORY llama PROPERTIES SKIP_UNITY_BUILD_INCLUSION ON)
# The copy's quoted includes ("llama-context.h", ...) resolve through the llama target's own include path (its src/).
target_include_directories(llama PRIVATE ${LLAMA_SRC}/src)
