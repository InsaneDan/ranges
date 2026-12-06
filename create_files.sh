#!/bin/sh

mkdir -p data/nested

# Создание файлов длиной 5 байт
printf "hello" > data/a.txt
printf "world" > data/b.txt

# файл вне целевой папки
printf "secret" > data/nested/secret.txt

# Создание data/sample.bin (300 байт: 0..255, затем 0..43)
LC_ALL=C awk 'BEGIN { for (i = 0; i < 300; i++) printf "%c", i % 256 }' > data/sample.bin

# Создание data/short.bin (40 байт: 0..39)
LC_ALL=C awk 'BEGIN { for (i = 0; i < 40; i++) printf "%c", i }' > data/short.bin

# Создание data/empty.bin (0 байт: пустой)
LC_ALL=C awk > data/empty.bin
