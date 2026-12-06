mkdir -p out
curl -D out/closed.txt -o out/closed.bin -H "Range: 0-99" http://localhost:8081/files/getBytes/sample.bin_
curl -D out/open.txt -o out/open.bin -H "Range: 100-" http://localhost:8081/files/getBytes/sample.bin_
curl -D out/suffix.txt -o out/suffix.bin -H "Range: -50" http://localhost:8081/files/getBytes/sample.bin_
curl -D out/short.txt -o out/short.bin -H "Range: -50" http://localhost:8081/files/getBytes/short.bin_
curl -D out/whole.txt -o out/whole.bin -H "Range: 0-299" http://localhost:8081/files/getBytes/sample.bin_