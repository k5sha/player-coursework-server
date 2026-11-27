# 🎵 Music Player Server

[![Java](https://img.shields.io/badge/Java-25-f89820?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Maven Compiler](https://img.shields.io/badge/Maven_Compiler-3.16.0-C71A36?logo=apachemaven&logoColor=white)](https://maven.apache.org/plugins/maven-compiler-plugin/)
[![SQLite JDBC](https://img.shields.io/badge/SQLite_JDBC-3.54.1.0-003B57?logo=sqlite&logoColor=white)](https://github.com/xerial/sqlite-jdbc)

## 💡 Ідея 
Легкий HTTP-медіасервер без важких фреймворків, вбудований `com.sun.net.httpserver.HttpServer`, JSON-серіалізація через Gson, каталог треків і плейлистів у SQLite (`tracks.db`) та локальне файлове сховище `media/`

## ⚙️ Можливості

- **Багатопотокова обробка запитів** - `HttpServer` з пулом робочих потоків
- **Каталог у SQLite** - централізоване збереження треків і плейлистів у `tracks.db` з автоматичним створенням таблиць при старті сервера
- **Автосканування `media/`** - під час запуску нові аудіофайли (`.mp3`, `.flac`, `.ogg`, `.wav`, `.aiff`, `.au`) автоматично реєструються в каталозі
- **Завантаження та віддача файлів** - прийом аудіо через `multipart/form-data` з метаданими (`title`, `artist`, `album`, `durationSeconds`), потокова віддача файлів клієнту і видалення треків разом із фізичним файлом із `media/`
- **Плейлисти** - збереження та оновлення за назвою (upsert) і видалення за ідентифікатором
- **Захист від path traversal** - нормалізація шляхів із перевіркою приналежності до `media/` та санітизація імен файлів
- **Логування в консоль** - простий логер `[HH:mm:ss] [INFO|WARN|ERROR]` і коректне зупинення сервера через shutdown hook

## 📡 REST API

| Метод | Ендпоінт | Опис |
|:-----:|----------|------|
| `GET` | `/health` | Перевірка стану сервера - `{"status":"ok"}` |
| `GET` | `/tracks` | Повний список треків (JSON) |
| `POST` | `/tracks` | Реєстрація треку з JSON-тіла, обов'язкові поля - `location` та `durationSeconds` (або `durationMs`) |
| `POST` | `/tracks/upload` | Завантаження аудіофайлу через `multipart/form-data`: частини `file` (обов'язкова), `title`, `artist`, `album`, `durationSeconds` |
| `GET` | `/tracks/{id}/file` | Потокова віддача аудіофайлу треку з відповідним `Content-Type` |
| `DELETE` | `/tracks/{id}` | Видалення трека разом із файлом із `media/` (підтримується також `?id={id}`) |
| `GET` | `/playlists` | Список усіх плейлистів |
| `POST` | `/playlists` | Створення або оновлення плейлиста за назвою |
| `DELETE` | `/playlists/{id}` | Видалення плейлиста за ідентифікатором |

> Помилки повертаються як `{"error": "…"}` з кодами `400` / `404` / `405` / `500`.


## 📁 Структура проєкту

```text
player-coursework-server/
├── media/                                # сховище аудіофайлів (створюється автоматично)
├── src/main/java/ua/kpi/musicplayer/
│   ├── Main.java                         # HTTP-сервер, маршрути та обробники запитів
│   ├── ServerLogger.java                 # консольний логер
│   ├── model/
│   │   ├── Track.java                    # модель треку
│   │   └── Playlist.java                 # модель плейлиста
│   └── repository/
│       ├── TrackRepository.java          # доступ до таблиці tracks
│       └── PlaylistRepository.java       # доступ до таблиці playlists
├── pom.xml                               # Maven-конфігурація
└── tracks.db                             # база SQLite (створюється під час роботи)
```

`media/` і `tracks.db` створюються під час роботи сервера

## 🚀 Запуск

**Вимоги**: JDK 25, Apache Maven

```bash
# 1. Зібрати та встановити модулі у локальний репозиторій Maven
mvn clean compile

# 2. Запуск сервера 
mvn exec:java "-Dexec.mainClass=ua.kpi.musicplayer.Main"
```

У консолі з'явиться `[HH:mm:ss] [INFO] Server started: http://localhost:8080`.

Перевірка працездатності:

```bash
curl http://localhost:8080/health
# {"status":"ok"}
```

