# 🎵 Music Player Server 1.0.0

Легкий HTTP-медіасервер для **Windows**, **macOS** і **Linux**.
Вбудований `com.sun.net.httpserver.HttpServer`, JSON через Gson, каталог треків
і плейлистів у SQLite (`tracks.db`), аудіофайли — у `media/`.

## 📦 Що в релізі

| Платформа | Файл | Що всередині |
|---|---|---|
| Windows | `MusicPlayerServer-1.0.0-windows-X64.zip` | `musicplayer-server.jar`, `run-server.bat`, README |
| macOS | `MusicPlayerServer-1.0.0-macos-X64.tar.gz` | `musicplayer-server.jar`, `run-server.sh`, README |
| Linux | `MusicPlayerServer-1.0.0-linux-X64.tar.gz` | `musicplayer-server.jar`, `run-server.sh`, README |

Сервер — це один кросплатформний fat-jar; для запуску потрібна **Java 25**
(JDK або JRE).

## 🚀 Як запустити

### Windows

1. Встановіть [JDK 25](https://adoptium.net/) і додайте `java` до `PATH`.
2. Розпакуйте архів.
3. Запустіть `run-server.bat`.

Або вручну:

```bat
java --enable-native-access=ALL-UNNAMED -jar musicplayer-server.jar
```

### macOS / Linux

1. Встановіть JDK 25.
2. Розпакуйте архів:

```bash
tar -xzf MusicPlayerServer-1.0.0-linux-X64.tar.gz
# або
tar -xzf MusicPlayerServer-1.0.0-macos-X64.tar.gz
```

3. Запустіть:

```bash
chmod +x run-server.sh
./run-server.sh
```

Або вручну:

```bash
java --enable-native-access=ALL-UNNAMED -jar musicplayer-server.jar
```

У консолі з'явиться:

```text
[HH:mm:ss] [INFO] Server started: http://localhost:8080
```

Перевірка:

```bash
curl http://localhost:8080/health
# {"status":"ok"}
```

## ⚙️ Налаштування

За замовчуванням:

- адреса — `http://localhost:8080`;
- медіа — каталог `media/` поруч із jar;
- база — `tracks.db` поруч із jar.

Параметри командного рядка мають найвищий пріоритет:

```bash
java -jar musicplayer-server.jar \
  --port=8080 \
  --media=media \
  --db=tracks.db \
  --config=application.properties
```

Також читаються `application.properties` у робочому каталозі,
`config/application.properties` та `~/.musicplayer/application.properties`.

## 🛠 Збірка з джерел

**Вимоги:** JDK 25, Apache Maven 3.10+.

### Windows (PowerShell)

```powershell
git clone https://github.com/k5sha/player-coursework-server.git
cd player-coursework-server
mvn -B -DskipTests package
java --enable-native-access=ALL-UNNAMED -jar target\musicplayer-server.jar
```

### macOS / Linux

```bash
git clone https://github.com/k5sha/player-coursework-server.git
cd player-coursework-server
mvn -B -DskipTests package
java --enable-native-access=ALL-UNNAMED -jar target/musicplayer-server.jar
```

Запуск у режимі розробки:

```bash
mvn exec:java "-Dexec.mainClass=ua.kpi.musicplayer.Main"
```

Перевірка компіляції:

```bash
mvn clean compile
```

## 📡 REST API

| Метод | Ендпоінт | Опис |
|:-----:|---|---|
| `GET` | `/health` | Перевірка стану сервера |
| `GET` | `/tracks` | Список треків |
| `POST` | `/tracks` | Реєстрація треку з JSON |
| `POST` | `/tracks/upload` | Завантаження аудіофайлу (`multipart/form-data`) |
| `GET` | `/tracks/{id}/file` | Потокова віддача аудіофайлу |
| `DELETE` | `/tracks/{id}` | Видалення треку разом із файлом |
| `GET` | `/playlists` | Список плейлистів |
| `POST` | `/playlists` | Створення/оновлення плейлиста |
| `DELETE` | `/playlists/{id}` | Видалення плейлиста |

## 📁 Дані

| Шлях | Призначення |
|---|---|
| `media/` | аудіофайли (створюється автоматично) |
| `tracks.db` | SQLite-база треків і плейлистів (створюється автоматично) |

Детальніше про проєкт — у [README.md](README.md).
