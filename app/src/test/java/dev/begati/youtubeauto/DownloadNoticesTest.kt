package dev.begati.youtubeauto

import org.junit.Assert.assertEquals
import org.junit.Test

/** NOTICE-01..03 (spec download-notices): the title of the notice a download leaves when it ends. */
class DownloadNoticesTest {
    private val str: (Int, Any?) -> String = { id, arg -> pt(id, arg) }

    @Test
    fun `NOTICE-01 a finished download says Video baixado`() {
        assertEquals("Vídeo baixado", noticeTitle(null, str))
    }

    @Test
    fun `NOTICE-02 a download with no space says Sem espaco para baixar`() {
        assertEquals("Sem espaço para baixar", noticeTitle(R.string.dl_reason_space, str))
    }

    @Test
    fun `NOTICE-03 another failure says Nao deu para baixar with its reason`() {
        assertEquals("Não deu para baixar: recusado pelo YouTube", noticeTitle(R.string.dl_reason_refused, str))
        assertEquals("Não deu para baixar: ao vivo", noticeTitle(R.string.dl_reason_live, str))
        assertEquals("Não deu para baixar: privado", noticeTitle(R.string.dl_reason_private, str))
    }
}
