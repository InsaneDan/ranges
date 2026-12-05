package com.training.ranges

import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Bean

@SpringBootApplication
@ConfigurationPropertiesScan
class RangesApplication {

    private val log = LoggerFactory.getLogger(RangesApplication::class.java)

    @Bean
    fun logFilesDirectory(properties: FilesProperties): ApplicationRunner =
        ApplicationRunner {
            log.info("Files directory: {}", properties.directory)
        }
}

fun main(args: Array<String>) {
    runApplication<RangesApplication>(*args)
}