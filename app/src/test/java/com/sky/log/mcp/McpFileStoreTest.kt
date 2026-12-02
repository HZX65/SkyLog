package com.sky.log.mcp

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class McpFileStoreTest {

    @Test
    fun downloadRequiresTheMatchingToken() {
        val file = Files.createTempFile("skylog-mcp", ".txt").toFile()
        file.writeText("hello")
        try {
            val registered = McpFileStore.register(file, "logs.txt", "text/plain")
            assertNotNull(registered)
            val (id, token) = registered!!
            assertNotNull(McpFileStore.get(id, token))
            assertNull(McpFileStore.get(id, token + "x"))
            assertNull(McpFileStore.get("missing", token))
        } finally {
            file.delete()
        }
    }
}
