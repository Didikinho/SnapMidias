# SnapMidias — Downloader Minimalista (yt-dlp + FFmpeg + aria2c)

Downloader minimalista para Android (8.0+ / API 26–35) alimentado por **`yausername/youtubedl-android` (`0.18.1`)** com **yt-dlp**, **FFmpeg** e **aria2c** embutidos, mantendo **0% de consumo de bateria em segundo plano quando inativo**.

## Recursos principais
- **Motor real `yt-dlp` + `FFmpeg` + `aria2c`**:
  - Compatível com YouTube, Instagram (Reels/Posts), TikTok, X/Twitter, Reddit, Vimeo e centenas de sites.
  - Combinação automática de vídeo + áudio em alta resolução (**1080p / Melhor**) em MP4 via FFmpeg embutido.
  - Aceleração com `aria2c` (`--downloader libaria2c.so`).
- **Áudio em MP3 verdadeiro (FFmpeg)**:
  - **Alta (320k)**: `-x --audio-format mp3 --audio-quality 0 --embed-metadata`
  - **Compacta (128k)**: `-x --audio-format mp3 --audio-quality 128K --embed-metadata`
- **Compartilhamento rápido (estilo SnapTube)**:
  - Ao compartilhar um link de outro app para o **SnapMidias**, o link é preenchido automaticamente e um bottom-sheet minimalista abre pronto para iniciar **Vídeo (MP4)** ou **Áudio (MP3 320kbps)** em **1 clique**.
- **Zero bateria em segundo plano**:
  - Sem `BOOT_COMPLETED`, sem `WorkManager`, sem `AlarmManager`, sem `WakeLock`.
  - Inicialização lazy de `YoutubeDL`, `FFmpeg` e `Aria2c` somente ao baixar ou ao clicar manualmente em **Atualizar yt-dlp** nas Opções.
  - `DownloadService` (`START_NOT_STICKY`) encerra imediatamente (`stopForeground` + `stopSelf`) ao concluir, cancelar ou falhar.
- **Armazenamento e visual preservados**:
  - Salva em `Downloads/LinkDrop` via `MediaStore.Downloads` (Android 10+) e mantém todos os IDs, cores (claro/escuro) e histórico de recentes.

## Como compilar o APK (Universal único)
O projeto usa `io.github.junkfood02.youtubedl-android:0.18.1` (Maven Central) configurado com `ndk.abiFilters 'arm64-v8a', 'armeabi-v7a'` e `useLegacyPackaging = true` + `android:extractNativeLibs="true"`, gerando um **único APK universal (`SnapMidias.apk`)** compatível com celulares Android 64-bit e 32-bit.

```bash
# Compilar APK universal único
./gradlew assembleRelease
```

No GitHub Actions (`.github/workflows/build-apk.yml`), cada push gera e assina automaticamente o artefato **`SnapMidias-Universal-APK`** contendo apenas o **`SnapMidias.apk`**.
