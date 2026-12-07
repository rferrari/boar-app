package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadMirrorTest {
    private val pack = "https://github.com/rferrari/boar-app/releases/download/knowledge-packs/wiki-essential-en-5500c-r2.sqlite"
    private val hf = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/abc/Qwen3-1.7B-Q4_K_M.gguf"

    @Test fun `a normal build fetches every file from its own address`() {
        assertEquals(pack, DownloadMirror.url(pack, base = ""))
        assertEquals(hf, DownloadMirror.url(hf, base = ""))
    }

    @Test fun `a mirror build fetches BOAR's own files from the mirror, by file name`() {
        assertEquals("http://127.0.0.1:8899/wiki-essential-en-5500c-r2.sqlite", DownloadMirror.url(pack, base = "http://127.0.0.1:8899/"))
        val boarHf = "https://huggingface.co/datasets/BOAR-App/boar-knowledge/resolve/main/wiki-essential-en-5500c-r2.sqlite"
        assertEquals("http://127.0.0.1:8899/wiki-essential-en-5500c-r2.sqlite", DownloadMirror.url(boarHf, base = "http://127.0.0.1:8899"))
    }

    @Test fun `a mirror build leaves other hosts alone`() {
        assertEquals(hf, DownloadMirror.url(hf, base = "http://127.0.0.1:8899"))
    }
}
