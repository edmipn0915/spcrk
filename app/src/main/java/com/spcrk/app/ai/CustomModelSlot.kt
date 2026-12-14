package com.spcrk.app.ai

/**
 * 「專屬模型」預留位的單一改點。
 *
 * 這個位子固定釘在本地模型頁，等使用者的自訂／微調模型就緒後放入即可生效，
 * 不需要改動任何其他程式碼。
 *
 * 之所以要 ID 與 FILE_NAME 對得上：LocalModelViewModel.loadAndUse() 是以
 * "${model.id}.gguf" 作為檔名規則，兩者一致才能沿用既有載入流程、不需特例分支。
 *
 * 對話模板不由這裡決定：JNI 會讀 GGUF 內嵌的 tokenizer.chat_template，
 * 讀不到才退回 chatml（見 app/src/main/cpp/llama_jni.cpp 的 Session::chat_template）。
 * 因此模型轉檔時把模板轉正確即可，這裡刻意不寫死任何模板。
 */
object CustomModelSlot {

    const val ID = "spcrk-custom"

    const val FILE_NAME = "spcrk-custom.gguf"

    const val DISPLAY_NAME = "專屬模型"

    const val TYPE = "llm"

    const val STATUS_RESERVED = "reserved"

    const val STATUS_READY = "ready"
}
