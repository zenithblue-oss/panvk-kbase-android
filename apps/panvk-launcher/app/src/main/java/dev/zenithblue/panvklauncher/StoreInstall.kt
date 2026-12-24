// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

/** One part of a file. [id]: MD5 of the packed bytes, [md5]: of the unpacked ones. */
class StoreChunk(val id: String, val packedSize: Long, val md5: String, val size: Long)

/** [path] as the store sent it: not checked yet. */
class StoreFile(val path: String, val chunks: List<StoreChunk>)
class StoreFiles(val files: List<StoreFile>, val folders: List<String>)
