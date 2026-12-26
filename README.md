# BoardOverlay

Плавающее окно поверх любого экрана. Раз в 1.5 секунды снимает кадр, читает доску 8×8 по шаблонам фигур, отдаёт FEN в Stockfish и показывает лучший ход.

## Перед сборкой положить свои файлы

- `app/src/main/assets/stockfish` — бинарь arm64, без расширения
- `app/src/main/assets/pieces/wK.png` `wQ.png` `wR.png` `wB.png` `wN.png` `wP.png`
- `app/src/main/assets/pieces/bK.png` `bQ.png` `bR.png` `bB.png` `bN.png` `bP.png` — 64×64

## Сборка

Нужны JDK 17 и Android SDK 34. В Android Studio: Open → этот каталог. Либо:

```bash
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

На телефоне: разрешение «поверх других окон», уведомления и захват экрана. Потом открыть партию, нажать ⚙ и отметить левый верхний и правый нижний угол доски.
