# Arsip Versi v1.1.0 (Sesudah Update 6 Fitur)

## Berkas Binary
- **File APK:** `DetikWar-v1.1.0-debug.apk`
- **Ukuran:** `6.845.424` byte
- **SHA-256:** `8D3EA89AB6CDE45833D2EB11DA5913A6F813C58E38E6135EF2F521D702E26B19`

## Ringkasan Pembaruan dari v1.0.0
1. Jendela overlay kompak (`212dp` default) yang dapat diubah ukurannya (`160dp - 320dp`) via pegangan sudut kanan bawah atau slider, dengan skala font dan timeline proporsional.
2. Efek kedap-kedip tepi merah 5Hz selama 1,5 detik terakhir sebelum target dengan tombol toggle On/Off.
3. Opasitas overlay diperluas ke rentang `75% - 100%`.
4. Agregasi NTP multi-sampel (1 warm-up + 7 probe, filter outlier RTT, median 3 sampel tercepat, dispersi `±ms`, auto-resync 30 detik, resync manual).
5. Kustomisasi marker progress bar dipisahkan koma (misal `0.4` atau `2.5, 2.0, 1.5, 1.0, 0.4` atau `2, 1, 0.3`), diurutkan otomatis dari besar ke kecil.
6. Mode Click-Through berbasis `FLAG_NOT_TOUCHABLE` dengan kontrol mematikan dari tombol notifikasi, Quick Settings Tile, dan layar utama aplikasi.
