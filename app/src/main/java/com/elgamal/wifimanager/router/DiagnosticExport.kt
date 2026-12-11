package com.elgamal.wifimanager.router

import android.content.Context
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Saves the router's pages to a zip for troubleshooting. Passwords, keys, tokens and cookies are removed first. */
object DiagnosticExport {
    suspend fun export(context: Context, adapter: RouterAdapter, header: String): File {
        val pages = try { adapter.dumpPages() } catch (e: Exception) { mapOf("error" to (e.message ?: "")) }
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, "router-diagnostic-${System.currentTimeMillis()}.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("README.txt"))
            z.write((header + "\nPasswords, keys, tokens and cookies were removed from these files.\n").toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("attempts-log.txt"))
            z.write(adapter.log.report(header).toByteArray())
            z.closeEntry()
            pages.forEach { (name, body) ->
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "index" }
                z.putNextEntry(ZipEntry("pages/$safe.txt"))
                z.write(Redactor.redactText(body).toByteArray())
                z.closeEntry()
            }
        }
        return f
    }
}
