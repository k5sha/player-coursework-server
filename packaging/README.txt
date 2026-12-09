Music Player Server 1.0.0
=========================

Потрібен Java 25 (JDK або JRE).

Windows
-------
  run-server.bat
  або:
  java --enable-native-access=ALL-UNNAMED -jar musicplayer-server.jar

macOS / Linux
-------------
  chmod +x run-server.sh
  ./run-server.sh
  або:
  java --enable-native-access=ALL-UNNAMED -jar musicplayer-server.jar

За замовчуванням сервер слухає http://localhost:8080,
медіафайли зберігає в media/, базу — у tracks.db.

Параметри командного рядка:
  --port=8080
  --media=media
  --db=tracks.db
  --config=application.properties

Перевірка працездатності:
  curl http://localhost:8080/health
  # {"status":"ok"}

Детальніше: RELEASE.md у репозиторії.
