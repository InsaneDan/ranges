package com.training.ranges

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "app.files")
class FilesProperties {

    lateinit var directory: String

}
