package com.training.ranges.controller

import com.training.ranges.dto.FileItem
import com.training.ranges.service.FileService
import jakarta.validation.constraints.Pattern
import org.springframework.core.io.FileSystemResource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpRange
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.MediaTypeFactory
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

@RestController
@RequestMapping("/files")
class FileController(private val fileService: FileService) {

    /**
     * Получить список всех файлов, доступных для скачивания
     *
     * @return the file items
     */
    @GetMapping
    fun files(): List<FileItem>  {
        return fileService.list()
    }

    /**
     * Получить часть файла в виде массива байтов (json).
     * Если не указан диапазон - весь файл
     *
     * @param fileName the file name
     * @param rangeBytes
     * @return the response entity
     */
    @GetMapping("/getBytes/{fileName}")
    fun download(@PathVariable fileName: String,
                 @RequestHeader(name = HttpHeaders.RANGE, required = false)
                 @Pattern(regexp = "^[0-9]*-[0-9]*\$") rangeBytes: String?): ResponseEntity<*> {
        val path = fileService.find(fileName) ?: return ResponseEntity.notFound().build<Void>()
        if (rangeBytes.isNullOrBlank()) {
            return full(path, fileName)
        }
        return partial(path, rangeBytes)
    }

    private fun full(path: Path, fileName: String): ResponseEntity<FileSystemResource> {
        val resource = FileSystemResource(path)
        val types = MediaTypeFactory.getMediaTypes(fileName)
        val mediaType = types.firstOrNull() ?: MediaType.APPLICATION_OCTET_STREAM
        val size = try {
            Files.size(path)
        } catch (exception: IOException) {
            throw UncheckedIOException(exception)
        }
        return ResponseEntity.ok()
            .contentType(mediaType)
            .contentLength(size)
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .body(resource)
    }

    /**
     * Partial
     *
     * @param path
     * @param range
     * @return the response entity
     */
    private fun partial(path: Path, range: String?): ResponseEntity<*> {
        // если в диапазон передали только числа - дописать префикс для правильного парсинга
        val ranges = try {
            HttpRange.parseRanges(
                range?.let { if (it.startsWith("bytes=")) it else "bytes=$it" }
            )
        } catch (e: IllegalArgumentException) {
            return unsatisfiable(path)
        }
        // если больше 1 диапазона //TODO добавить обработку нескольких диапазонов
        if (ranges.size != 1) {
            return ResponseEntity.badRequest().build<Void>()
        }
        val resource = FileSystemResource(path)
        // если диапазон выходит за допустимые границы
        val region = try {
            ranges[0].toResourceRegion(resource)
        } catch (e: IllegalArgumentException) {
            return unsatisfiable(path)
        }
        val types = MediaTypeFactory.getMediaTypes(path.fileName.toString())
        val mediaType = types.firstOrNull() ?: MediaType.APPLICATION_OCTET_STREAM
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
            .contentType(mediaType)
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .body(region)
    }

    /**
     * Возвращает HTTP 416, в заголовке - размер файла
     *
     * @param path
     * @return the response entity
     * @throws UncheckedIOException - если файл отсутствует
     */
    private fun unsatisfiable(path: Path): ResponseEntity<Void> {
        val size = try {
            Files.size(path)
        } catch (exception: IOException) {
            throw UncheckedIOException(exception)
        }
        return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
            .header(HttpHeaders.CONTENT_RANGE, "bytes = */$size")
            .build()
    }

}