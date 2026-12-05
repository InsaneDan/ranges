package com.training.ranges.dto

class FileItem {

    constructor(name: String, size: Long) {
        this.name = name
        this.size = size
    }

    var name: String
    var size: Long
}