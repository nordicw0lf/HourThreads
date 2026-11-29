package app.hourstracker

import android.content.ContentResolver
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MAX_CONTRACT_BYTES = 32L * 1024 * 1024
private const val MAX_CONTRACT_PAGES = 60
private const val MAX_PAGE_CHARACTERS = 24_000
private const val PDF_EXTENSION_VERSION = 13

internal class ContractImportException(@get:StringRes val messageId: Int) : Exception()

internal fun supportsContractImport(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= PDF_EXTENSION_VERSION)

internal suspend fun readContractPdf(resolver: ContentResolver, uri: Uri): List<ContractSuggestion> =
    withContext(Dispatchers.IO) {
        if (!supportsContractImport()) throw ContractImportException(R.string.contract_android_version)
        val pages = resolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            if (descriptor.statSize > MAX_CONTRACT_BYTES) {
                throw ContractImportException(R.string.contract_pdf_too_large)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                readPlatformPdf(descriptor)
            } else {
                readBackportedPdf(descriptor)
            }
        } ?: throw ContractImportException(R.string.contract_pdf_unreadable)
        if (pages.all(String::isBlank)) throw ContractImportException(R.string.contract_pdf_no_text)
        extractContractTerms(pages).ifEmpty { throw ContractImportException(R.string.contract_no_terms) }
    }

@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
private suspend fun readPlatformPdf(descriptor: ParcelFileDescriptor): List<String> =
    PdfRenderer(descriptor).use { pdf ->
        readPages(pdf.pageCount) { index ->
            pdf.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text } }
        }
    }

@RequiresExtension(extension = Build.VERSION_CODES.S, version = PDF_EXTENSION_VERSION)
private suspend fun readBackportedPdf(descriptor: ParcelFileDescriptor): List<String> =
    PdfRendererPreV(descriptor).use { pdf ->
        readPages(pdf.pageCount) { index ->
            pdf.openPage(index).use { page -> page.textContents.joinToString("\n") { it.text } }
        }
    }

private suspend fun readPages(count: Int, readPage: (Int) -> String): List<String> {
    if (count > MAX_CONTRACT_PAGES) throw ContractImportException(R.string.contract_pdf_too_large)
    return List(count) { index ->
        currentCoroutineContext().ensureActive()
        readPage(index).also {
            if (it.length > MAX_PAGE_CHARACTERS) throw ContractImportException(R.string.contract_pdf_too_large)
        }
    }
}
