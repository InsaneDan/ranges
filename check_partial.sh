#!/bin/sh

# --- УДАЛИТЬ СТАРЫЕ ПАПКИ ---
rm -rf data
rm -rf out

# --- СОЗДАТЬ ФАЙЛЫ ДЛЯ ТЕСТОВ ---
mkdir -p data/nested

# Создание файлов в каталоге раздачи, длина 5 байт
printf "hello" > data/a.txt
printf "world" > data/b.txt

# файл вне целевой папки (не должен отображаться)
printf "secret" > data/nested/secret.txt

# Создание data/sample.bin (300 байт: 0..255, затем 0..43)
LC_ALL=C awk 'BEGIN { for (i = 0; i < 300; i++) printf "%c", i % 256 }' > data/sample.bin

# Создание data/short.bin (40 байт: 0..39)
LC_ALL=C awk 'BEGIN { for (i = 0; i < 40; i++) printf "%c", i }' > data/short.bin

# Создание data/empty.bin (0 байт: пустой)
: > data/empty.bin

# --- ТЕСТОВЫЕ СЦЕНАРИИ ---
BASE_URL="http://localhost:8081"
PASS=0
FAIL=0

mkdir -p out

# --- Вспомогательные функции ---

log_step() {
    printf "\n=== %s ===\n" "$1"
}

pass() {
    printf "  ✅ %s\n" "$1"
    PASS=$((PASS + 1))
}

fail() {
    printf "  ❌ %s\n" "$1"
    FAIL=$((FAIL + 1))
}

# Проверка HTTP-статуса в файле заголовков
assert_status() {
    file="$1"
    expected="$2"
    desc="$3"
    actual=$(awk 'NR==1 {print $2}' "$file" | tr -d '\r')
    if [ "$actual" = "$expected" ]; then
        pass "$desc (HTTP $actual)"
    else
        fail "$desc: ожидался HTTP $expected, получен '$actual'"
    fi
}

# Проверка наличия заголовка (без учёта регистра имени)
assert_header() {
    file="$1"
    header_name="$2"
    expected_val="$3"
    desc="$4"
    # Ищем заголовок, убираем \r и пробелы после двоеточия
    actual=$(tr -d '\r' < "$file" | grep -i "^${header_name}:" | head -n 1 | sed -E 's/^[^:]+:[[:space:]]*//')
    if [ "$actual" = "$expected_val" ]; then
        pass "$desc ($header_name: $actual)"
    else
        fail "$desc: ожидался '$header_name: $expected_val', получено '$actual'"
    fi
}

# Проверка размера файла в байтах
assert_size() {
    file="$1"
    expected="$2"
    desc="$3"
    actual=$(wc -c < "$file" | tr -d ' ')
    if [ "$actual" -eq "$expected" ] 2>/dev/null; then
        pass "$desc (размер $actual байт)"
    else
        fail "$desc: ожидался размер $expected байт, получено '$actual'"
    fi
}

# Побайтовое сравнение двух файлов
assert_files_equal() {
    f1="$1"
    f2="$2"
    desc="$3"
    if cmp -s "$f1" "$f2"; then
        pass "$desc"
    else
        fail "$desc: файлы $f1 и $f2 различаются"
    fi
}

# Проверка наличия подстроки в файле
assert_contains() {
    file="$1"
    substr="$2"
    desc="$3"
    if grep -qF "$substr" "$file"; then
        pass "$desc"
    else
        fail "$desc: в $file не найдено '$substr'"
    fi
}

# --- Выполнение тестов ---

log_step "1. Подготовка исходных данных и запрос списков"
assert_size "data/sample.bin" 300 "Размер эталонного data/sample.bin"

curl -s -D out/files.txt -o out/1_files.json "$BASE_URL/files"
assert_status out/files.txt 200 "GET /files возвращает 200"

curl -s -D out/api-docs.txt -o out/api-docs.json "$BASE_URL/v3/api-docs"
assert_status out/api-docs.txt 200 "GET /v3/api-docs возвращает 200"
assert_contains out/api-docs.json "Ranges" "OpenAPI содержит упоминание Ranges"
assert_contains out/api-docs.json "/files" "OpenAPI содержит путь /files"
assert_contains out/api-docs.json "/files/getBytes/{fileName}" "OpenAPI содержит путь /files/getBytes/{fileName}"

curl -s -D out/files-swagger.txt -o out/files-swagger.json "$BASE_URL/files"
assert_status out/files-swagger.txt 200 "Повторный GET /files после api-docs возвращает 200"

log_step "2. HEAD и полный GET для a.txt"
curl -s -I "$BASE_URL/files/getBytes/a.txt" > out/a-head.txt
assert_status out/a-head.txt 200 "HEAD a.txt статус 200"
assert_header out/a-head.txt "Content-Type" "text/plain" "HEAD a.txt Content-Type"
assert_header out/a-head.txt "Content-Length" "5" "HEAD a.txt Content-Length"
assert_header out/a-head.txt "Accept-Ranges" "bytes" "HEAD a.txt Accept-Ranges"

curl -s -D out/a-headers.txt -o out/a.txt "$BASE_URL/files/getBytes/a.txt"
assert_status out/a-headers.txt 200 "GET a.txt статус 200"
assert_files_equal out/a.txt data/a.txt "Содержимое out/a.txt совпадает с data/a.txt"

log_step "3. Несуществующие файлы, каталоги и path traversal (ожидается 404)"
curl -s -D out/missing.txt -o /dev/null "$BASE_URL/files/getBytes/missing.txt"
assert_status out/missing.txt 404 "Несуществующий файл -> 404"

curl -s -D out/nested.txt -o /dev/null "$BASE_URL/files/getBytes/nested"
assert_status out/nested.txt 404 "Запрос каталога -> 404"

curl -s -D out/outside.txt -o /dev/null "$BASE_URL/files/getBytes/..%5README.md"
assert_status out/outside.txt 400 "Попытка выхода из каталога -> 400"

log_step "4. Несуществующие файлы с суффиксом _ (из начала скрипта)"
curl -s -D out/closed_u.txt -o /dev/null -H "Range: 0-99" "$BASE_URL/files/getBytes/sample.bin_"
assert_status out/closed_u.txt 404 "sample.bin_ (Range 0-99) -> 404"

curl -s -D out/open_u.txt -o /dev/null -H "Range: 100-" "$BASE_URL/files/getBytes/sample.bin_"
assert_status out/open_u.txt 404 "sample.bin_ (Range 100-) -> 404"

curl -s -D out/suffix_u.txt -o /dev/null -H "Range: -50" "$BASE_URL/files/getBytes/sample.bin_"
assert_status out/suffix_u.txt 404 "sample.bin_ (Range -50) -> 404"

curl -s -D out/short_u.txt -o /dev/null -H "Range: -50" "$BASE_URL/files/getBytes/short.bin_"
assert_status out/short_u.txt 404 "short.bin_ (Range -50) -> 404"

log_step "5. Валидные Range-запросы для sample.bin и short.bin"
curl -s -D out/closed.txt -o out/closed.bin -H "Range: 0-99" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/closed.txt 206 "Закрытый диапазон 0-99 -> 206"
assert_size out/closed.bin 100 "Длина closed.bin"

# Проверка значений байтов в closed.bin (байт[i] == i)
ok=true
i=0
while [ "$i" -lt 100 ]; do
    b=$(od -An -t u1 -j "$i" -N 1 out/closed.bin | tr -d ' ')
    if [ "$b" -ne "$i" ]; then
        ok=false
        break
    fi
    i=$((i + 1))
done
if [ "$ok" = true ]; then
    pass "Байты closed.bin соответствуют 0..99"
else
    fail "Ошибка в байтах closed.bin на позиции $i (ожидалось $i, получено $b)"
fi

curl -s -D out/open.txt -o out/open.bin -H "Range: 100-" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/open.txt 206 "Открытый диапазон 100- -> 206"
assert_size out/open.bin 200 "Длина open.bin"

curl -s -D out/suffix.txt -o out/suffix.bin -H "Range: -50" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/suffix.txt 206 "Суффикс -50 -> 206"
assert_size out/suffix.bin 50 "Длина suffix.bin"

# Проверка значений байтов в suffix.bin (байты с 250 по 299)
ok=true
i=0
while [ "$i" -lt 50 ]; do
    expect=$(((250 + i) % 256))
    b=$(od -An -t u1 -j "$i" -N 1 out/suffix.bin | tr -d ' ')
    if [ "$b" -ne "$expect" ]; then
        ok=false
        break
    fi
    i=$((i + 1))
done
if [ "$ok" = true ]; then
    pass "Байты suffix.bin соответствуют 250..299 (mod 256)"
else
    fail "Ошибка в байтах suffix.bin на позиции $i (ожидалось $expect, получено $b)"
fi

curl -s -D out/short.txt -o out/short.bin -H "Range: -50" "$BASE_URL/files/getBytes/short.bin"
assert_status out/short.txt 206 "Суффикс -50 длиннее short.bin -> 206"
assert_files_equal out/short.bin data/short.bin "out/short.bin совпадает с data/short.bin"

curl -s -D out/whole.txt -o out/whole.bin -H "Range: 0-299" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/whole.txt 206 "Полный диапазон 0-299 -> 206"
assert_files_equal out/whole.bin data/sample.bin "out/whole.bin совпадает с data/sample.bin"

curl -s -D out/sample-full.txt -o out/sample-full.bin "$BASE_URL/files/getBytes/sample.bin"
assert_status out/sample-full.txt 200 "sample.bin без Range -> 200"
assert_files_equal out/sample-full.bin data/sample.bin "out/sample-full.bin совпадает с data/sample.bin"

log_step "6. Граничные случаи, ошибки парсинга и 416 Range Not Satisfiable"
curl -s -D out/multi.txt -o /dev/null -H "Range: 0-1,2-3" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/multi.txt 400 "Несколько диапазонов (0-1,2-3) -> 400"

curl -s -D out/beyond-far.txt -o /dev/null -H "Range: 1000-2000" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/beyond-far.txt 416 "Старт далеко за концом (1000-2000) -> 416"
assert_header out/beyond-far.txt "Content-Range" "bytes */300" "Content-Range для 1000-2000"

curl -s -D out/beyond-edge.txt -o /dev/null -H "Range: 300-399" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/beyond-edge.txt 416 "Старт на границе конца (300-399) -> 416"
assert_header out/beyond-edge.txt "Content-Range" "bytes */300" "Content-Range для 300-399"

curl -s -D out/unparsed.txt -o /dev/null -H "Range: 9223372036854775808-0" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/unparsed.txt 416 "Переполнение long -> 416"
assert_header out/unparsed.txt "Content-Range" "bytes */300" "Content-Range при переполнении long"

curl -s -D out/empty-range.txt -o /dev/null -H "Range: 0-0" "$BASE_URL/files/getBytes/empty.bin"
assert_status out/empty-range.txt 416 "Пустой файл с Range 0-0 -> 416"
assert_header out/empty-range.txt "Content-Range" "bytes */0" "Content-Range для пустого файла"

curl -s -D out/empty-full.txt -o out/empty-full.bin "$BASE_URL/files/getBytes/empty.bin"
assert_status out/empty-full.txt 200 "Пустой файл без Range -> 200"
assert_header out/empty-full.txt "Content-Length" "0" "Content-Length пустого файла"
assert_size out/empty-full.bin 0 "Размер скачанного empty-full.bin"

curl -s -D out/still-206.txt -o /dev/null -H "Range: 0-99" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/still-206.txt 206 "Повторный Range 0-99 не сломан веткой 416 -> 206"

log_step "7. Сценарий докачки файла по частям"
curl -s -D out/head1.txt -o out/part1.bin -H "Range: 0-99" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/head1.txt 206 "Докачка часть 1 (0-99) -> 206"
assert_size out/part1.bin 100 "Размер part1.bin"

curl -s -D out/head2.txt -o out/part2.bin -H "Range: 100-" "$BASE_URL/files/getBytes/sample.bin"
assert_status out/head2.txt 206 "Докачка часть 2 (100-) -> 206"
assert_header out/head2.txt "Content-Range" "bytes 100-299/300" "Content-Range для части 2"
assert_size out/part2.bin 200 "Размер part2.bin"

cat out/part1.bin out/part2.bin > out/result.bin
assert_size out/result.bin 300 "Размер склеенного result.bin"
assert_files_equal out/result.bin data/sample.bin "Склеенный result.bin побайтово совпадает с data/sample.bin"

log_step "8. Докачка getChunk без заголовка Range"
rm -f out/sample.bin out/sample.bin.part

curl -s -D out/chunk-missing.txt -o /dev/null "$BASE_URL/files/getChunk/missing.txt?chunkSize=100"
assert_status out/chunk-missing.txt 404 "getChunk неизвестного файла -> 404"

curl -s -D out/getchunk1.txt -o out/getchunk1.bin "$BASE_URL/files/getChunk/sample.bin?chunkSize=100"
assert_status out/getchunk1.txt 206 "getChunk первый чанк -> 206"
assert_header out/getchunk1.txt "Content-Range" "bytes 0-99/300" "Content-Range первого чанка"
assert_header out/getchunk1.txt "Content-Length" "100" "Content-Length первого чанка"
assert_header out/getchunk1.txt "Accept-Ranges" "bytes" "Accept-Ranges первого чанка"
assert_header out/getchunk1.txt "Content-Disposition" "inline;filename=sample.bin" "Content-Disposition первого чанка"
assert_size out/getchunk1.bin 100 "Размер тела первого чанка"
assert_size out/sample.bin.part 100 "Размер sample.bin.part после первого чанка"
assert_files_equal out/sample.bin.part out/getchunk1.bin "sample.bin.part совпадает с телом первого чанка"

ok=true
i=0
while [ "$i" -lt 100 ]; do
    b=$(od -An -t u1 -j "$i" -N 1 out/getchunk1.bin | tr -d ' ')
    if [ "$b" -ne "$i" ]; then
        ok=false
        break
    fi
    i=$((i + 1))
done
if [ "$ok" = true ]; then
    pass "Байты первого чанка соответствуют 0..99"
else
    fail "Ошибка в байтах первого чанка на позиции $i (ожидалось $i, получено $b)"
fi

curl -s -D out/getchunk2.txt -o out/getchunk2.bin "$BASE_URL/files/getChunk/sample.bin?chunkSize=100"
assert_status out/getchunk2.txt 206 "getChunk второй чанк -> 206"
assert_header out/getchunk2.txt "Content-Range" "bytes 100-199/300" "Content-Range второго чанка"
assert_header out/getchunk2.txt "Content-Length" "100" "Content-Length второго чанка"
assert_size out/getchunk2.bin 100 "Размер тела второго чанка"
assert_size out/sample.bin.part 200 "Размер sample.bin.part после второго чанка"

ok=true
i=0
while [ "$i" -lt 100 ]; do
    expect=$(((100 + i) % 256))
    b=$(od -An -t u1 -j "$i" -N 1 out/getchunk2.bin | tr -d ' ')
    if [ "$b" -ne "$expect" ]; then
        ok=false
        break
    fi
    i=$((i + 1))
done
if [ "$ok" = true ]; then
    pass "Байты второго чанка соответствуют 100..199 (mod 256)"
else
    fail "Ошибка в байтах второго чанка на позиции $i (ожидалось $expect, получено $b)"
fi

curl -s -D out/getchunk3.txt -o out/getchunk3.bin "$BASE_URL/files/getChunk/sample.bin?chunkSize=100"
assert_status out/getchunk3.txt 200 "getChunk последний чанк -> 200"
assert_header out/getchunk3.txt "Content-Length" "300" "Content-Length полного файла"
assert_header out/getchunk3.txt "Content-Disposition" "inline;filename=sample.bin" "Content-Disposition полного файла"
assert_size out/getchunk3.bin 300 "Размер тела полного файла"
assert_files_equal out/getchunk3.bin data/sample.bin "Тело полного ответа совпадает с data/sample.bin"
assert_size out/sample.bin 300 "Размер собранного out/sample.bin"
assert_files_equal out/sample.bin data/sample.bin "out/sample.bin совпадает с data/sample.bin"
if [ ! -f out/sample.bin.part ]; then
    pass "sample.bin.part удалён после сборки"
else
    fail "sample.bin.part остался после сборки"
fi

curl -s -D out/getchunk4.txt -o out/getchunk4.bin "$BASE_URL/files/getChunk/sample.bin?chunkSize=100"
assert_status out/getchunk4.txt 200 "Повторный getChunk уже собранного файла -> 200"
assert_header out/getchunk4.txt "Content-Length" "300" "Content-Length повторного полного ответа"
assert_files_equal out/getchunk4.bin data/sample.bin "Повторный ответ совпадает с data/sample.bin"
if [ ! -f out/sample.bin.part ]; then
    pass "Повторный getChunk не создаёт sample.bin.part"
else
    fail "Повторный getChunk снова создал sample.bin.part"
fi

log_step "9. Многопоточная загрузка getParallel"
log_step "Создание большого файла"
# large.bin, 1048576 байт (1 МиБ), байт с индексом i равен i % 256
LC_ALL=C awk 'BEGIN { for (i = 0; i < 1048576; i++) printf "%c", i % 256 }' > data/large.bin
assert_size data/large.bin 1048576 "Размер data/large.bin"

rm -rf out/large.bin out/large.bin.parts

curl -s -D out/parallel-missing.txt -o /dev/null "$BASE_URL/files/getParallel/missing.txt?chunkSize=262144&threads=3"
assert_status out/parallel-missing.txt 404 "getParallel неизвестного файла -> 404"

seconds=$(curl -s -D out/parallel.txt -o out/parallel.bin -w "%{time_total}" "$BASE_URL/files/getParallel/large.bin?chunkSize=262144&threads=3")
assert_status out/parallel.txt 200 "getParallel large.bin -> 200"
assert_header out/parallel.txt "Content-Length" "1048576" "Content-Length large.bin"
assert_header out/parallel.txt "Content-Disposition" "inline;filename=large.bin" "Content-Disposition large.bin"
assert_size out/parallel.bin 1048576 "Размер тела getParallel"
assert_files_equal out/parallel.bin data/large.bin "Тело getParallel совпадает с data/large.bin"
assert_size out/large.bin 1048576 "Размер собранного out/large.bin"
assert_files_equal out/large.bin data/large.bin "out/large.bin совпадает с data/large.bin"
if [ ! -d out/large.bin.parts ]; then
    pass "Каталог large.bin.parts удалён после сборки"
else
    fail "Каталог large.bin.parts остался после сборки"
fi
printf "  время полной загрузки large.bin chunkSize=262144 threads=3: %s с\n" "$seconds"

rm -f out/large.bin
mkdir -p out/large.bin.parts
LC_ALL=C awk 'BEGIN { for (i = 0; i < 10; i++) printf "%c", i % 256 }' > out/large.bin.parts/0
assert_size out/large.bin.parts/0 10 "Короткая часть 0 перед повторной загрузкой"

seconds=$(curl -s -D out/parallel-resume.txt -o out/parallel-resume.bin -w "%{time_total}" "$BASE_URL/files/getParallel/large.bin?chunkSize=262144&threads=3")
assert_status out/parallel-resume.txt 200 "getParallel дочитывает недостающие части -> 200"
assert_header out/parallel-resume.txt "Content-Length" "1048576" "Content-Length после докачки частей"
assert_files_equal out/parallel-resume.bin data/large.bin "Тело после докачки частей совпадает с data/large.bin"
assert_files_equal out/large.bin data/large.bin "out/large.bin после докачки частей совпадает с data/large.bin"
if [ ! -d out/large.bin.parts ]; then
    pass "Каталог large.bin.parts удалён после докачки частей"
else
    fail "Каталог large.bin.parts остался после докачки частей"
fi
printf "  время полной загрузки large.bin после короткой части, chunkSize=262144 threads=3: %s с\n" "$seconds"

curl -s -D out/parallel-again.txt -o out/parallel-again.bin "$BASE_URL/files/getParallel/large.bin?chunkSize=262144&threads=3"
assert_status out/parallel-again.txt 200 "Повторный getParallel уже собранного файла -> 200"
assert_files_equal out/parallel-again.bin data/large.bin "Повторный getParallel совпадает с data/large.bin"
if [ ! -d out/large.bin.parts ]; then
    pass "Повторный getParallel не создаёт large.bin.parts"
else
    fail "Повторный getParallel снова создал large.bin.parts"
fi

log_step "10. getParallel chunkSize=500 threads=3"
rm -rf out/large.bin out/large.bin.parts
seconds=$(curl -s -D out/parallel-500-3.txt -o out/parallel-500-3.bin -w "%{time_total}" "$BASE_URL/files/getParallel/large.bin?chunkSize=500&threads=3")
assert_status out/parallel-500-3.txt 200 "getParallel chunkSize=500 threads=3 -> 200"
assert_header out/parallel-500-3.txt "Content-Length" "1048576" "Content-Length chunkSize=500 threads=3"
assert_header out/parallel-500-3.txt "Content-Disposition" "inline;filename=large.bin" "Content-Disposition chunkSize=500 threads=3"
assert_size out/parallel-500-3.bin 1048576 "Размер тела chunkSize=500 threads=3"
assert_files_equal out/parallel-500-3.bin data/large.bin "Тело chunkSize=500 threads=3 совпадает с data/large.bin"
assert_files_equal out/large.bin data/large.bin "out/large.bin после chunkSize=500 threads=3 совпадает с data/large.bin"
if [ ! -d out/large.bin.parts ]; then
    pass "Каталог large.bin.parts удалён после chunkSize=500 threads=3"
else
    fail "Каталог large.bin.parts остался после chunkSize=500 threads=3"
fi
printf "  время полной загрузки large.bin chunkSize=500 threads=3: %s с\n" "$seconds"

log_step "11. getParallel chunkSize=500 threads=10"
rm -rf out/large.bin out/large.bin.parts
seconds=$(curl -s -D out/parallel-500-10.txt -o out/parallel-500-10.bin -w "%{time_total}" "$BASE_URL/files/getParallel/large.bin?chunkSize=500&threads=10")
assert_status out/parallel-500-10.txt 200 "getParallel chunkSize=500 threads=10 -> 200"
assert_header out/parallel-500-10.txt "Content-Length" "1048576" "Content-Length chunkSize=500 threads=10"
assert_header out/parallel-500-10.txt "Content-Disposition" "inline;filename=large.bin" "Content-Disposition chunkSize=500 threads=10"
assert_size out/parallel-500-10.bin 1048576 "Размер тела chunkSize=500 threads=10"
assert_files_equal out/parallel-500-10.bin data/large.bin "Тело chunkSize=500 threads=10 совпадает с data/large.bin"
assert_files_equal out/large.bin data/large.bin "out/large.bin после chunkSize=500 threads=10 совпадает с data/large.bin"
if [ ! -d out/large.bin.parts ]; then
    pass "Каталог large.bin.parts удалён после chunkSize=500 threads=10"
else
    fail "Каталог large.bin.parts остался после chunkSize=500 threads=10"
fi
printf "  время полной загрузки large.bin chunkSize=500 threads=10: %s с\n" "$seconds"

# --- Итоги ---
printf "\n========================================\n"
printf "ИТОГО: Пройдено: %d | Провалено: %d\n" "$PASS" "$FAIL"
printf "========================================\n"

printf "\nУдалить папки data и out? (y/N): "
read -r ans
case "$ans" in
    [yY]|[yY][eE][sS]|[дД]|[дД][аА])
        # --- УДАЛИТЬ ПАПКИ ---
        rm -rf data
        rm -rf out
        printf "Папки удалены.\n"
        ;;
    *)
        printf "Папки оставлены.\n"
        ;;
esac

printf "\nНажмите Enter, чтобы закрыть окно..."
read -r _

if [ "$FAIL" -gt 0 ]; then
    exit 1
fi
exit 0
