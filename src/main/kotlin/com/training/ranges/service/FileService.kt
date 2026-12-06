package com.training.ranges.service

import com.training.ranges.FilesProperties
import com.training.ranges.dto.FileItem
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.exists
import kotlin.streams.asSequence

@Service
class FileService(private val properties: FilesProperties) {

    private val log = LoggerFactory.getLogger(FileService::class.java)

    /**
     * Каталог раздачи из настройки `app.files.directory`.
     */
    val directory = Path.of(properties.directory)

    /**
     * Возвращает обычные файлы каталога раздачи.
     *
     * Каталога нет — пустой список. Вложенные папки не обходятся.
     * Ошибка чтения одного пути пропускает этот путь, остальные файлы остаются.
     *
     * @return имя и размер каждого файла, по алфавиту имени
     */
    fun list(): List<FileItem> =
        directory
            .takeIf(Path::exists)
            ?.let { dir ->
                Files.list(dir).use { stream ->
                    stream.asSequence()
                        .mapNotNull(::toItem)
                        .sortedBy(FileItem::name)
                        .toList()
                }
            }
            .orEmpty()

    /**
     * Собирает элемент списка из обычного файла.
     *
     * Каталог и ошибка чтения атрибутов дают `null`: такой путь в список не попадает.
     *
     * @param path путь внутри каталога раздачи
     * @return имя и размер или `null`
     */
    private fun toItem(path: Path): FileItem? =
        runCatching { Files.readAttributes(path, BasicFileAttributes::class.java) }
            .onFailure { log.warn("Error reading file: {}", path, it) }
            .getOrNull()
            ?.takeIf(BasicFileAttributes::isRegularFile)
            ?.let { attrs -> FileItem(path.fileName.toString(), attrs.size()) }

    /**
     * Ищет обычный файл по имени внутри каталога раздачи.
     *
     * Пустое имя, символ `/`, `\`, последовательность `..`, каталог вместо файла
     * и отсутствующий файл дают `null`. Содержимое файла здесь не читается.
     *
     * @param fileName имя из адреса, без каталога
     * @return путь к файлу или `null`
     */
    fun find(fileName: String): Path? {
        if (fileName.isBlank() || fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) {
            return null
        }
        var base = Path.of(properties.directory).toAbsolutePath().normalize()
        val target = base.resolve(fileName).normalize()
        if (!target.startsWith(base) || !Files.isRegularFile(target)) {
            return null
        }
        return target
    }
}