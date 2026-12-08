package ua.kpi.musicplayer;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ua.kpi.musicplayer.config.AppConfig;
import ua.kpi.musicplayer.model.Playlist;
import ua.kpi.musicplayer.model.Track;
import ua.kpi.musicplayer.repository.Database;
import ua.kpi.musicplayer.repository.PlaylistRepository;
import ua.kpi.musicplayer.repository.TrackRepository;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class Main {
    private static int port = AppConfig.DEFAULT_PORT;
    private static String dbPath = AppConfig.DEFAULT_DB_PATH;
    private static Path mediaDir =
            Path.of(AppConfig.DEFAULT_MEDIA_DIR).toAbsolutePath().normalize();
    private static final List<String> AUDIO_EXTENSIONS =
            List.of(".mp3", ".flac", ".ogg", ".wav", ".aiff", ".aif", ".au");

    private static final Gson GSON = new Gson();
    private static TrackRepository repository;
    private static PlaylistRepository playlistRepository;

    public static void main(String[] args) throws IOException {
        AppConfig config = AppConfig.load(args);
        port = config.port();
        dbPath = config.dbPath().toString();
        mediaDir = config.mediaDir().toAbsolutePath().normalize();

        Path databaseFile = Path.of(dbPath).toAbsolutePath().normalize();
        Path databaseParent = databaseFile.getParent();
        if (databaseParent != null) {
            Files.createDirectories(databaseParent);
        }
        Files.createDirectories(mediaDir);

        Database database = new Database(databaseFile.toString());
        database.initialize();

        repository = new TrackRepository(database);
        playlistRepository = new PlaylistRepository(database);
        ServerLogger.info("Configuration: " + config.summary());

        scanMediaDirectory();

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        server.setExecutor(executor);

        server.createContext("/health", Main::handleHealth);
        server.createContext("/tracks", Main::handleTracks);
        server.createContext("/playlists", Main::handlePlaylists);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            executor.shutdown();
        }));

        server.start();
        ServerLogger.info("Server started: http://localhost:" + port);
    }

    private static void scanMediaDirectory() {
        List<Path> files;

        try (var stream = Files.list(mediaDir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(Main::isAudioFile)
                    .sorted()
                    .toList();
        } catch (IOException e) {
            ServerLogger.error("Media scan failed: " + e.getMessage());
            return;
        }

        int imported = 0;

        for (Path file : files) {
            String fileName = file.getFileName().toString();

            if (repository.existsByFileName(fileName)) {
                continue;
            }

            Track track = new Track();
            track.setTitle(fileNameWithoutExtension(fileName));
            track.setArtist("Unknown Artist");
            track.setDurationSeconds(0);
            track.setLocation("media/" + fileName);
            track.setFileName(fileName);

            repository.save(track);
            imported++;
            ServerLogger.info("Media track imported: id=" + track.getId() + ", file=" + fileName);
        }

        ServerLogger.info("Media scan finished: files=" + files.size() + ", imported=" + imported);
    }

    private static boolean isAudioFile(Path file) {
        String lower = file.getFileName().toString().toLowerCase();

        for (String extension : AUDIO_EXTENSIONS) {
            if (lower.endsWith(extension)) {
                return true;
            }
        }

        return false;
    }

    private static void handleHealth(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, "{\"status\":\"ok\"}");
    }

    private static void handleTracks(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        ServerLogger.info(method + " " + exchange.getRequestURI());

        try {
            if (path.startsWith("/tracks/") && path.endsWith("/file")) {
                Long fileTrackId = parseId(path.substring("/tracks/".length(), path.length() - "/file".length()));

                if (fileTrackId == null) {
                    ServerLogger.warn("Track file requested with invalid id: " + path);
                    sendJson(exchange, 404, error("Track not found"));
                } else if ("GET".equals(method)) {
                    handleGetTrackFile(exchange, fileTrackId);
                } else {
                    sendJson(exchange, 405, error("Method not allowed"));
                }
                return;
            }

            if ("POST".equals(method) && "/tracks/upload".equals(path)) {
                handleUploadTrack(exchange);
                return;
            }

            switch (method) {
                case "GET" -> handleGetTracks(exchange);
                case "POST" -> handleCreateTrack(exchange);
                case "DELETE" -> handleDeleteTrack(exchange);
                default -> sendJson(exchange, 405, error("Method not allowed"));
            }
        } catch (Exception e) {
            ServerLogger.error("Request failed: " + e.getMessage());
            sendJson(exchange, 500, error("Internal server error"));
        }
    }

    private static void handleGetTracks(HttpExchange exchange) throws IOException {
        List<Track> tracks = repository.findAll();
        sendJson(exchange, 200, GSON.toJson(tracks));
    }

    private static void handleGetTrackFile(HttpExchange exchange, long id) throws IOException {
        Track track = repository.findById(id);

        if (track == null) {
            ServerLogger.warn("Track file requested, track not found: id=" + id);
            sendJson(exchange, 404, error("Track not found"));
            return;
        }

        if (isBlank(track.getFileName())) {
            ServerLogger.warn("Track file requested, no file stored: id=" + id);
            sendJson(exchange, 404, error("Track has no stored file"));
            return;
        }

        Path file = mediaDir.resolve(track.getFileName()).normalize();

        if (!file.startsWith(mediaDir) || !Files.isRegularFile(file)) {
            ServerLogger.warn("Track file requested, file missing: id=" + id + ", file=" + track.getFileName());
            sendJson(exchange, 404, error("File not found"));
            return;
        }

        exchange.getResponseHeaders().set("Content-Type", audioContentType(track.getFileName()));
        exchange.sendResponseHeaders(200, Files.size(file));

        try (InputStream in = Files.newInputStream(file);
             OutputStream out = exchange.getResponseBody()) {
            in.transferTo(out);
        }

        ServerLogger.info("Track file sent: id=" + id + ", file=" + track.getFileName()
                + ", size=" + Files.size(file));
    }

    private static void handleCreateTrack(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        Track track;
        try {
            track = GSON.fromJson(body, Track.class);
        } catch (JsonSyntaxException e) {
            logBadRequest(exchange, "Invalid JSON", body);
            sendJson(exchange, 400, error("Invalid JSON"));
            return;
        }

        if (track == null) {
            logBadRequest(exchange, "Request body is empty", body);
            sendJson(exchange, 400, error("Request body is empty"));
            return;
        }

        if (track.getDurationSeconds() <= 0 && track.getDurationMs() > 0) {
            track.setDurationSeconds((int) (track.getDurationMs() / 1000));
        }

        if (isBlank(track.getLocation()) || track.getDurationSeconds() <= 0) {
            logBadRequest(exchange, "Fields durationSeconds and location are required", body);
            sendJson(exchange, 400, error("Fields durationSeconds and location are required"));
            return;
        }

        if (isBlank(track.getTitle())) {
            track.setTitle(fileNameWithoutExtension(track.getLocation()));
        }

        if (isBlank(track.getArtist())) {
            track.setArtist("Unknown Artist");
        }

        Track saved = repository.save(track);
        sendJson(exchange, 201, GSON.toJson(saved));
    }

    private static void handleUploadTrack(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        String boundary = extractBoundary(contentType);

        if (boundary == null) {
            ServerLogger.warn("POST /tracks/upload 400: invalid Content-Type: " + contentType);
            sendJson(exchange, 400, error("Content-Type must be multipart/form-data with boundary"));
            return;
        }

        byte[] body = exchange.getRequestBody().readAllBytes();
        String text = new String(body, StandardCharsets.ISO_8859_1);

        String title = null;
        String artist = null;
        String album = null;
        String originalFileName = null;
        byte[] fileBytes = null;
        int durationSeconds = 0;

        for (String part : text.split(Pattern.quote("--" + boundary))) {
            int headerEnd = part.indexOf("\r\n\r\n");
            if (headerEnd < 0) {
                continue;
            }

            String headers = part.substring(0, headerEnd);
            String value = part.substring(headerEnd + 4);

            if (value.endsWith("\r\n")) {
                value = value.substring(0, value.length() - 2);
            }

            String name = partParam(headers, "name");
            String fileName = partParam(headers, "filename");

            if ("file".equals(name) && fileName != null) {
                originalFileName = stripPath(fileName);
                fileBytes = value.getBytes(StandardCharsets.ISO_8859_1);
            } else if ("title".equals(name)) {
                title = value;
            } else if ("artist".equals(name)) {
                artist = value;
            } else if ("album".equals(name)) {
                album = value;
            } else if ("durationSeconds".equals(name)) {
                try {
                    durationSeconds = Integer.parseInt(value.trim());
                } catch (NumberFormatException ignored) {
                    durationSeconds = 0;
                }
            }
        }

        if (fileBytes == null || fileBytes.length == 0 || isBlank(originalFileName)) {
            ServerLogger.warn("POST /tracks/upload 400: file part 'file' is required");
            sendJson(exchange, 400, error("File part 'file' is required"));
            return;
        }

        String storedName = System.currentTimeMillis() + "_" + sanitizeFileName(originalFileName);
        Path target = mediaDir.resolve(storedName);
        Files.write(target, fileBytes);

        Track track = new Track();
        track.setTitle(isBlank(title) ? fileNameWithoutExtension(originalFileName) : title);
        track.setArtist(isBlank(artist) ? "Unknown Artist" : artist);
        track.setAlbum(isBlank(album) ? null : album);
        track.setDurationSeconds(durationSeconds);
        track.setLocation(originalFileName);
        track.setFileName(storedName);

        Track saved;
        try {
            saved = repository.save(track);
        } catch (RuntimeException e) {
            Files.deleteIfExists(target);
            throw e;
        }

        ServerLogger.info("Track file uploaded: id=" + saved.getId() + ", file=" + storedName
                + ", size=" + fileBytes.length);
        sendJson(exchange, 201, GSON.toJson(saved));
    }

    private static void handleDeleteTrack(HttpExchange exchange) throws IOException {
        Long id = extractId(exchange);

        if (id == null) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            logBadRequest(exchange, "Missing or invalid track id", body);
            sendJson(exchange, 400, error("Missing or invalid track id"));
            return;
        }

        Track track = repository.findById(id);

        if (track == null) {
            ServerLogger.warn("Track not found for delete: id=" + id);
            sendJson(exchange, 404, error("Track not found"));
            return;
        }

        if (!repository.deleteById(id)) {
            ServerLogger.warn("Track not found for delete: id=" + id);
            sendJson(exchange, 404, error("Track not found"));
            return;
        }

        ServerLogger.info("Track deleted: id=" + id + ", title=" + track.getTitle());
        deleteTrackFile(id, track);

        exchange.sendResponseHeaders(204, -1);
        exchange.close();
    }

    private static void deleteTrackFile(long trackId, Track track) {
        String fileName = track.getFileName();

        if (isBlank(fileName)) {
            String location = track.getLocation();

            if (!isBlank(location) && location.startsWith("media/")) {
                fileName = location.substring("media/".length());
            }
        }

        if (isBlank(fileName)) {
            return;
        }

        if (repository.existsByFileName(fileName)) {
            ServerLogger.info("Track file kept, used by other tracks: id=" + trackId + ", file=" + fileName);
            return;
        }

        Path file = mediaDir.resolve(fileName).normalize();

        if (!file.startsWith(mediaDir) || file.equals(mediaDir)) {
            ServerLogger.warn("Refused to delete file outside media dir: id=" + trackId + ", file=" + fileName);
            return;
        }

        try {
            if (Files.deleteIfExists(file)) {
                ServerLogger.info("Track file deleted: id=" + trackId + ", file=" + fileName);
            } else {
                ServerLogger.warn("Track file not found on disk: id=" + trackId + ", file=" + fileName);
            }
        } catch (IOException e) {
            ServerLogger.error("Failed to delete track file: id=" + trackId + ", file=" + fileName
                    + ", error=" + e.getMessage());
        }
    }

    private static void handlePlaylists(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        ServerLogger.info(method + " " + exchange.getRequestURI());

        try {
            switch (method) {
                case "GET" -> handleGetPlaylists(exchange);
                case "POST" -> handleCreatePlaylist(exchange);
                case "DELETE" -> handleDeletePlaylist(exchange);
                default -> sendJson(exchange, 405, error("Method not allowed"));
            }
        } catch (Exception e) {
            ServerLogger.error("Request failed: " + e.getMessage());
            sendJson(exchange, 500, error("Internal server error"));
        }
    }

    private static void handleGetPlaylists(HttpExchange exchange) throws IOException {
        List<Playlist> playlists = playlistRepository.findAll();
        sendJson(exchange, 200, GSON.toJson(playlists));
    }

    private static void handleCreatePlaylist(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        Playlist playlist;
        try {
            playlist = GSON.fromJson(body, Playlist.class);
        } catch (JsonSyntaxException e) {
            logBadRequest(exchange, "Invalid JSON", body);
            sendJson(exchange, 400, error("Invalid JSON"));
            return;
        }

        if (playlist == null) {
            logBadRequest(exchange, "Request body is empty", body);
            sendJson(exchange, 400, error("Request body is empty"));
            return;
        }

        if (isBlank(playlist.getName())) {
            logBadRequest(exchange, "Field name is required", body);
            sendJson(exchange, 400, error("Field name is required"));
            return;
        }

        if (playlist.getLocations() == null) {
            playlist.setLocations(new ArrayList<>());
        }

        Playlist saved = playlistRepository.save(playlist);
        sendJson(exchange, 201, GSON.toJson(saved));
    }

    private static void handleDeletePlaylist(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String prefix = "/playlists/";

        if (!path.startsWith(prefix)) {
            ServerLogger.warn("Playlist delete requested without id: " + path);
            sendJson(exchange, 400, error("Missing or invalid playlist id"));
            return;
        }

        Long id = parseId(path.substring(prefix.length()));

        if (id == null) {
            ServerLogger.warn("Playlist delete requested with invalid id: " + path);
            sendJson(exchange, 400, error("Missing or invalid playlist id"));
            return;
        }

        if (!playlistRepository.deleteById(id)) {
            ServerLogger.warn("Playlist not found for delete: id=" + id);
            sendJson(exchange, 404, error("Playlist not found"));
            return;
        }

        ServerLogger.info("Playlist deleted: id=" + id);
        sendJson(exchange, 200, "{\"status\":\"deleted\",\"id\":" + id + "}");
    }

    private static String extractBoundary(String contentType) {
        if (contentType == null || !contentType.toLowerCase().startsWith("multipart/form-data")) {
            return null;
        }

        for (String part : contentType.split(";")) {
            String value = part.trim();

            if (value.startsWith("boundary=")) {
                String boundary = value.substring("boundary=".length());

                if (boundary.length() > 1 && boundary.startsWith("\"") && boundary.endsWith("\"")) {
                    boundary = boundary.substring(1, boundary.length() - 1);
                }

                return boundary.isBlank() ? null : boundary;
            }
        }

        return null;
    }

    private static String partParam(String headers, String param) {
        String lower = headers.toLowerCase();
        int index = lower.indexOf(param + "=\"");

        if (index < 0) {
            return null;
        }

        int start = index + param.length() + 2;
        int end = headers.indexOf('"', start);
        return end < 0 ? null : headers.substring(start, end);
    }

    private static String stripPath(String fileName) {
        int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
        return slash >= 0 ? fileName.substring(slash + 1) : fileName;
    }

    private static String sanitizeFileName(String fileName) {
        String clean = stripPath(fileName).replaceAll("[^A-Za-z0-9._-]", "_");
        return clean.isBlank() ? "track" : clean;
    }

    private static String audioContentType(String fileName) {
        String lower = fileName.toLowerCase();

        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".ogg")) {
            return "audio/ogg";
        }
        if (lower.endsWith(".flac")) {
            return "audio/flac";
        }
        if (lower.endsWith(".aiff") || lower.endsWith(".aif")) {
            return "audio/aiff";
        }
        if (lower.endsWith(".au")) {
            return "audio/basic";
        }

        return "application/octet-stream";
    }


    private static Long extractId(HttpExchange exchange) {
        String path = exchange.getRequestURI().getPath();
        String prefix = "/tracks/";

        if (path.length() > prefix.length() && path.startsWith(prefix)) {
            return parseId(path.substring(prefix.length()));
        }

        String query = exchange.getRequestURI().getQuery();
        if (query != null) {
            for (String param : query.split("&")) {
                String[] parts = param.split("=", 2);
                if (parts.length == 2 && parts[0].equals("id")) {
                    return parseId(parts[1]);
                }
            }
        }

        return null;
    }

    private static Long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String fileNameWithoutExtension(String location) {
        String name = location;

        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }

        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }

        return name.isBlank() ? "Unknown Track" : name;
    }

    private static String error(String message) {
        return GSON.toJson(Map.of("error", message));
    }

    private static void logBadRequest(HttpExchange exchange, String reason, String body) {
        ServerLogger.warn(exchange.getRequestMethod() + " " + exchange.getRequestURI()
                + " 400: " + reason + " | body: " + body);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);

        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
