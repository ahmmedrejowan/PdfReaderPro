package com.rejowan.pdfreaderpro.presentation.components.pdf

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.JavascriptInterface
import com.rejowan.pdfreaderpro.presentation.components.pdf.PdfViewer.Companion.PDF_VIEWER_URL
import com.rejowan.pdfreaderpro.presentation.components.pdf.PdfViewer.PageScrollMode
import com.rejowan.pdfreaderpro.presentation.components.pdf.PdfViewer.PageSpreadMode
import com.rejowan.pdfreaderpro.presentation.components.pdf.js.getBoolean
import com.rejowan.pdfreaderpro.presentation.components.pdf.js.toJsHex
import com.rejowan.pdfreaderpro.presentation.components.pdf.model.SideBarTreeItem
import com.rejowan.pdfreaderpro.presentation.components.pdf.model.DocumentHighlight
import com.rejowan.pdfreaderpro.presentation.components.pdf.model.TappedHighlight
import com.rejowan.pdfreaderpro.presentation.components.pdf.model.TextSelection
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.json.JSONObject

@Suppress("Unused")
internal class WebInterface(private val pdfViewer: PdfViewer) {
    private var findMatchStarted = false

    @JavascriptInterface
    fun onLoadSuccess(count: Int) = post {
        pdfViewer.pagesCount = count
        pdfViewer.setUpActualScaleValues {
            pdfViewer.scalePageTo(pdfViewer.actualDefaultPageScale)
        }
        pdfViewer.dispatchRotationChange(pdfViewer.pageRotation, false)
        pdfViewer.dispatchSnapChange(pdfViewer.snapPage, false)

        pdfViewer.dispatchSinglePageArrangement(pdfViewer.singlePageArrangement, false)
        pdfViewer.dispatchPageAlignMode(pdfViewer.pageAlignMode, false)
        @OptIn(PdfUnstableApi::class)
        pdfViewer.dispatchScrollSpeedLimit(pdfViewer.scrollSpeedLimit, false)

        pdfViewer.listeners.forEach { it.onPageLoadSuccess(count) }
    }

    @JavascriptInterface
    fun onLoadFailed(message: String, type: String = "") {
        onLoadFailed(exceptionFrom(message, type))
    }

    fun onLoadFailed(exception: Exception) = post {
        pdfViewer.listeners.forEach { it.onPageLoadFailed(exception) }
    }

    @JavascriptInterface
    fun onProgressChange(progress: Int) = post {
        pdfViewer.listeners.forEach { it.onProgressChange(progress / 100f) }
    }

    @JavascriptInterface
    fun onPageChange(pageNumber: Int) = post({ pdfViewer.currentPage != pageNumber }) {
        pdfViewer.currentPage = pageNumber
        pdfViewer.listeners.forEach { it.onPageChange(pageNumber) }
    }

    @JavascriptInterface
    fun onPageRendered(pageNumber: Int) = post {
        pdfViewer.listeners.forEach { it.onPageRendered(pageNumber) }
    }

    @JavascriptInterface
    fun onScaleChange(scale: Float, scaleValue: String) =
        post({ pdfViewer.currentPageScale != scale || pdfViewer.currentPageScaleValue != scaleValue }) {
            pdfViewer.currentPageScale = scale
            pdfViewer.currentPageScaleValue = scaleValue
            pdfViewer.listeners.forEach { it.onScaleChange(scale) }
        }

    @JavascriptInterface
    fun onFindMatchStart() = post {
        findMatchStarted = true
        pdfViewer.listeners.forEach { it.onFindMatchStart() }
    }

    @JavascriptInterface
    fun onFindMatchChange(current: Int, total: Int) = post {
        if (findMatchStarted) pdfViewer.listeners.forEach { it.onFindMatchChange(current, total) }
    }

    @JavascriptInterface
    fun onFindMatchComplete(found: Boolean) = post {
        if (findMatchStarted) pdfViewer.listeners.forEach { it.onFindMatchComplete(found) }
        findMatchStarted = false
    }

    @JavascriptInterface
    fun onScroll(currentOffset: Int, totalOffset: Int, isHorizontal: Boolean) = post {
        if (pdfViewer.pageScrollMode != PageScrollMode.SINGLE_PAGE)
            pdfViewer.listeners.forEach {
                it.onScrollChange(
                    currentOffset,
                    totalOffset,
                    isHorizontal
                )
            }
    }

    @JavascriptInterface
    fun onPasswordDialogChange(isOpen: Boolean) = post {
        pdfViewer.listeners.forEach { it.onPasswordDialogChange(isOpen) }
    }

    @JavascriptInterface
    fun onSpreadModeChange(ordinal: Int) = post {
        pdfViewer.listeners.forEach { it.onSpreadModeChange(PageSpreadMode.entries[ordinal]) }
    }

    @JavascriptInterface
    fun onScrollModeChange(ordinal: Int) = post {
        pdfViewer.listeners.forEach { it.onScrollModeChange(PageScrollMode.entries[ordinal]) }
    }

    @JavascriptInterface
    fun onSingleClick(x: Float, y: Float, width: Float, height: Float) = post {
        pdfViewer.listeners.forEach { it.onSingleClick(x, y, width, height) }
    }

    @JavascriptInterface
    fun onDoubleClick(x: Float, y: Float) = post {
        pdfViewer.listeners.forEach { it.onDoubleClick(x, y) }
    }

    @JavascriptInterface
    fun onLongClick() = post {
        pdfViewer.listeners.forEach { it.onLongClick() }
    }

    @JavascriptInterface
    fun onLinkClick(link: String) = post {
        if (!link.startsWith(PDF_VIEWER_URL))
            pdfViewer.listeners.forEach { it.onLinkClick(link) }
    }

    @JavascriptInterface
    fun onInternalJump(fromPage: Int) = post {
        pdfViewer.listeners.forEach { it.onInternalJump(fromPage) }
    }

    @JavascriptInterface
    fun getValidCustomProtocols(): String = pdfViewer.allowedCustomProtocols.joinToString { it }

    @JavascriptInterface
    fun getHighlightEditorColorsString() = pdfViewer.highlightEditorColors
        .joinToString(separator = ",") { "${it.first}=${it.second.toJsHex(includeAlpha = false)}" }

    @JavascriptInterface
    fun onPrintProcessStart() = post {
        pdfViewer.listeners.forEach { it.onPrintProcessStart() }
    }

    @JavascriptInterface
    fun onPrintProcessEnd(isCancelled: Boolean) = post {
        if (isCancelled) {
            pdfViewer.listeners.forEach { it.onPrintCancelled() }
        } else {
            pdfViewer.listeners.forEach { it.onPrintProcessEnd() }
            onAnnotationEditor("printed")
        }
    }

    @JavascriptInterface
    fun onPrintProcessProgress(progress: Float) = post {
        pdfViewer.listeners.forEach { it.onPrintProcessProgress(progress) }
    }

    @JavascriptInterface
    fun onSignaturesChanged(json: String) = post {
        pdfViewer.listeners.forEach { it.onSignaturesChanged(json) }
    }

    @JavascriptInterface
    fun onSignaturePlaced(success: Boolean) = post {
        pdfViewer.listeners.forEach { it.onSignaturePlaced(success) }
    }

    @JavascriptInterface
    fun onShowEditorMessage(message: String) = post {
        pdfViewer.listeners.forEach { it.onShowEditorMessage(message) }
    }

    @JavascriptInterface
    fun onAnnotationEditor(typeString: String?) = post {
        val type = PdfEditor.AnnotationEventType.parse(typeString)

        if (type !is PdfEditor.AnnotationEventType.Unknown)
            pdfViewer.editor.hasUnsavedChanges = type !is PdfEditor.AnnotationEventType.Saved

        pdfViewer.listeners.forEach { it.onAnnotationEditor(type) }
    }

    @JavascriptInterface
    fun onEditorStateChange(stateString: String) = post {
        val jsonState = JSONObject(stateString)
        val state = PdfEditor.EditorModeState(
            isTextHighlighterOn = jsonState.getBoolean("editorHighlightButton", false),
            isEditorFreeTextOn = jsonState.getBoolean("editorFreeTextButton", false),
            isEditorInkOn = jsonState.getBoolean("editorInkButton", false),
            isEditorStampOn = jsonState.getBoolean("editorStampButton", false),
        )

        pdfViewer.listeners.forEach { it.onEditorModeStateChange(state) }
    }

    @JavascriptInterface
    fun onOutlineLoaded(outlineJson: String) = post {
        val outline: List<SideBarTreeItem> = Json.decodeFromString(outlineJson)
        pdfViewer.outline = outline
        pdfViewer.listeners.forEach { it.onLoadOutline(outline) }
    }

    @JavascriptInterface
    fun onAutoScrollEnd() = post {
        pdfViewer.listeners.forEach { it.onAutoScrollEnd() }
    }

    /**
     * @param selectionJson A [TextSelection] as JSON, or "" when the selection was
     * cleared or holds nothing usable.
     */
    @JavascriptInterface
    fun onTextSelected(selectionJson: String) = post {
        val selection = parseSelection(selectionJson)
        pdfViewer.currentTextSelection = selection
        pdfViewer.listeners.forEach { it.onTextSelectionChange(selection) }
    }

    /** @param payload A JSON array of [DocumentHighlight]. */
    @JavascriptInterface
    fun onDocumentHighlightsLoaded(payload: String) = post {
        val highlights = try {
            Json.decodeFromString<List<DocumentHighlight>>(payload)
        } catch (e: SerializationException) {
            emptyList()
        } catch (e: IllegalArgumentException) {
            emptyList()
        }

        pdfViewer.listeners.forEach { it.onDocumentHighlightsLoaded(highlights) }
    }

    /** @param payload A [TappedHighlight] as JSON, or "" when nothing was hit. */
    @JavascriptInterface
    fun onHighlightTapped(payload: String) = post {
        val tapped = try {
            Json.decodeFromString<TappedHighlight>(payload)
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } ?: return@post

        pdfViewer.listeners.forEach { it.onHighlightTapped(tapped) }
    }

    /**
     * Decoding failures fall back to "nothing selected". The payload is built in JS,
     * so a malformed one should not take down the reader.
     */
    private fun parseSelection(selectionJson: String): TextSelection? {
        if (selectionJson.isBlank()) return null
        return try {
            Json.decodeFromString<TextSelection>(selectionJson).takeIf { it.quads.isNotEmpty() }
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    @JavascriptInterface
    fun onAttachmentsLoaded(attachmentJson: String) = post {
        val attachments: List<SideBarTreeItem> = Json.decodeFromString(attachmentJson)
        pdfViewer.attachments = attachments
        pdfViewer.listeners.forEach { it.onLoadAttachments(attachments) }
    }

    @JavascriptInterface
    fun onLoadProperties(
        title: String,
        subject: String,
        author: String,
        creator: String,
        producer: String,
        creationDate: String,
        modifiedDate: String,
        keywords: String,
        language: String,
        pdfFormatVersion: String,
        fileSize: Long,
        isLinearized: Boolean,
        encryptFilterName: String,
        isAcroFormPresent: Boolean,
        isCollectionPresent: Boolean,
        isSignaturesPresent: Boolean,
        isXFAPresent: Boolean,
        customJson: String
    ) = post {
        pdfViewer.properties = PdfDocumentProperties(
            title = title,
            subject = subject,
            author = author,
            creator = creator,
            producer = producer,
            creationDate = creationDate,
            modifiedDate = modifiedDate,
            keywords = keywords,
            language = language,
            pdfFormatVersion = pdfFormatVersion,
            fileSize = fileSize,
            isLinearized = isLinearized,
            encryptFilterName = encryptFilterName,
            isAcroFormPresent = isAcroFormPresent,
            isCollectionPresent = isCollectionPresent,
            isSignaturesPresent = isSignaturesPresent,
            isXFAPresent = isXFAPresent,
            customJson = customJson,
        ).apply { pdfViewer.listeners.forEach { it.onLoadProperties(this) } }
    }

    @JavascriptInterface
    fun createPrintJob() = post {
        pdfViewer.pdfPrintAdapter?.let { pdfPrintAdapter ->
            val printManager =
                pdfViewer.context.getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = "${pdfViewer.context.packageName} Document"

            pdfPrintAdapter.webView = pdfViewer.webView
            printManager.print(
                jobName,
                pdfPrintAdapter,
                PrintAttributes.Builder().build()
            )
        }
    }

    @JavascriptInterface
    fun conveyMessage(message: String?, type: String?, pageNum: String?) = post {
        pdfViewer.pdfPrintAdapter?.onMessage(message, type, pageNum?.toIntOrNull())
    }

    @JavascriptInterface
    fun handleBase64Data(base64Data: String, fileName: String?, mimeType: String?) {
        val fileBytes: ByteArray = Base64.decode(
            base64Data.replaceFirst("^data:application/pdf;base64,".toRegex(), ""),
            0
        )

        post {
            if (mimeType == "application/pdf" ||
                fileName?.endsWith(".pdf", ignoreCase = true) == true
            ) {
                // TODO: Remove onSavePdf in future
                pdfViewer.listeners.forEach {
                    @Suppress("DEPRECATION")
                    it.onSavePdf(fileBytes)
                }
                onAnnotationEditor("downloaded")
            }
            pdfViewer.listeners.forEach { it.onDownload(fileBytes, fileName, mimeType) }
        }
    }

    fun getBase64StringFromBlobUrl(blobUrl: String, fileName: String?, mimeType: String?): String? {
        if (blobUrl.startsWith("blob")) {
            return "var xhr = new XMLHttpRequest();" +
                    "xhr.open('GET', `$blobUrl`, true);" +
                    "xhr.setRequestHeader('Content-type',`${mimeType ?: "application/pdf"}`);" +
                    "xhr.responseType = 'blob';" +
                    "xhr.onload = function(e) {" +
                    "    if (this.status == 200) {" +
                    "        var blobResponse = this.response;" +
                    "        var reader = new FileReader();" +
                    "        reader.readAsDataURL(blobResponse);" +
                    "        reader.onloadend = function() {" +
                    "            base64data = reader.result;" +
                    "            JWI.handleBase64Data(base64data, `$fileName`, `$mimeType`);" +
                    "        }" +
                    "    }" +
                    "};" +
                    "xhr.send();"
        }
        return null
    }

    private inline fun post(
        crossinline condition: () -> Boolean = { true },
        runnable: Runnable
    ) {
        pdfViewer.mainHandler.post {
            if (condition()) runnable.run()
        }
    }
}
