package com.training.ranges.dto

import java.nio.file.Path

class FileChunk(
    var body: ByteArray,
    var start: Long,
    var end: Long,
    var total: Long,
    var ready: Path?
)