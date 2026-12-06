package com.training.ranges.controller

import com.training.ranges.dto.FileChunk
import com.training.ranges.dto.FileItem
import com.training.ranges.service.FileDownloadService
import com.training.ranges.service.FileService
import jakarta.validation.constraints.Pattern
import org.apache.catalina.webresources.FileResource
import org.slf4j.LoggerFactory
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
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.Files
import java.nio.file.Path

@RestController
@RequestMapping("/files")
class FileController(
    private val fileService: FileService,
    private val fileDownloadService: FileDownloadService
) {

    private val log = LoggerFactory.getLogger(FileService::class.java)

    /**
     * Возвращает обычные файлы каталога раздачи: имя и размер в байтах.
     * Вложенные папки в список не входят.
     *
     * @return файлы по алфавиту имени
     */
    @GetMapping
    fun files(): List<FileItem>  {
        return fileService.list()
    }

    /**
     * Возвращает файл целиком или один диапазон байтов
     *
     * Заголовок `Range` необязателен (только границы, без `bytes=`):
     * аннотация пропускает цифры и один дефис, например `0-99` или `100-`.
     * Пустое значение — весь файл и код 200. Одна пара границ — код 206.
     * Неизвестное имя, каталог и имя вне каталога раздачи — код 404.
     *
     * @param fileName имя файла внутри каталога раздачи, без пути
     * @param rangeBytes границы диапазона; `null`, если заголовка нет
     * @return файл, кусок файла, код 404, 400 или 416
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

    @GetMapping("/getChunk/{fileName}")
    fun getChunk(@PathVariable fileName: String,
                 @RequestParam chunkSize: Long): ResponseEntity<*> {
        val chunk = fileDownloadService.getChunk(fileName, chunkSize)
            ?: return ResponseEntity.notFound().build<Void>()
        return toResponse(fileName, chunk)
    }

    @GetMapping("/getParallel/{fileName}")
    fun getParallel(@PathVariable fileName: String,
                    @RequestParam chunkSize: Long,
                    @RequestParam threads: Int): ResponseEntity<*> {
        val path = fileDownloadService.getParallel(fileName, chunkSize, threads)
            ?: return ResponseEntity.notFound().build<Void>()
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
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline;filename=$fileName")
            .body(resource)
    }

    private fun toResponse(fileName: String, fileChunk: FileChunk): ResponseEntity<*> {
        val types = MediaTypeFactory.getMediaTypes(fileName)
        val mediaType = types.firstOrNull() ?: MediaType.APPLICATION_OCTET_STREAM
        val ready = fileChunk.ready
        if (ready != null) {
            return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(fileChunk.total)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline;filename=$fileName")
                .body(FileSystemResource(ready))
        }
        val contentRange = if (fileChunk.total == 0L) {
            "bytes */0"
        } else {
            "bytes ${fileChunk.start}-${fileChunk.end}/${fileChunk.total}"
        }
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
            .contentType(mediaType)
            .contentLength(fileChunk.body.size.toLong())
            .header(HttpHeaders.ACCEPT_RANGES, "bytes")
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline;filename=$fileName")
            .header(HttpHeaders.CONTENT_RANGE, contentRange)
            .body(fileChunk.body)
    }

    /**
     * Отдаёт файл целиком, код 200.
     *
     * Тип содержимого берётся по имени файла. В ответе длина файла
     * и заголовок `Accept-Ranges: bytes`.
     *
     * @param path файл внутри каталога раздачи
     * @param fileName имя из адреса, по нему выбирается тип содержимого
     * @return файл и заголовки полной отдачи
     */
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
     * Отдаёт один диапазон байтов, код 206.
     *
     * Если в строке нет префикса `bytes=`, он добавляется перед разбором.
     * Несколько диапазонов — код 400. Строку нельзя разобрать или начало
     * диапазона уже за концом файла — код 416.
     *
     * @param path файл внутри каталога раздачи
     * @param range границы из заголовка `Range`
     * @return кусок файла, код 400 или код 416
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
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline;filename=${path.fileName}.part")
            .body(region)
    }

    /**
     * Отказ 416: запрошенные байты из файла взять нельзя.
     *
     * В заголовке `Content-Range` передаётся размер файла. Тела в ответе нет.
     *
     * @param path файл, размер которого попадает в заголовок
     * @return ответ 416
     * @throws UncheckedIOException если размер прочитать не удалось
     */
    private fun unsatisfiable(path: Path): ResponseEntity<Void> {
        val size = try {
            Files.size(path)
        } catch (exception: IOException) {
            throw UncheckedIOException(exception)
        }
        return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
            .header(HttpHeaders.CONTENT_RANGE, "bytes */$size")
            .build()
    }

}