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
import ua.kpi.musicplayer.service.NotFoundException;
import ua.kpi.musicplayer.service.PlaylistService;
import ua.kpi.musicplayer.service.TrackService;
import ua.kpi.musicplayer.service.ValidationException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class Main {
    private static int port = AppConfig.DEFAULT_PORT;
    private static Path mediaDir =
            Path.of(AppConfig.DEFAULT_MEDIA_DIR).toAbsolutePath().normalize();

    private static final Gson GSON = new Gson();
    private static TrackService trackService;
    private static PlaylistService playlistService;

    public static void main(String[] args) throws IOException {
        AppConfig config = AppConfig.load(args);
        port = config.port();
        mediaDir = config.mediaDir().toAbsolutePath().normalize();

        Path databaseFile = config.dbPath().toAbsolutePath().normalize();
        Path databaseParent = databaseFile.getParent();
        if (databaseParent != null) {
            Files.createDirectories(databaseParent);
        }
        Files.createDirectories(mediaDir);

        Database database = new Database(databaseFile.toString());
        database.initialize();

        trackService = new TrackService(new TrackRepository(database), mediaDir);
        playlistService = new PlaylistService(new PlaylistRepository(database));
        ServerLogger.info("Configuration: " + config.summary());

        trackService.scanMediaDirectory();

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
        sendJson(exchange, 200, GSON.toJson(trackService.getAllTracks()));
    }

    private static void handleGetTrackFile(HttpExchange exchange, long id) throws IOException {
        TrackService.TrackFile trackFile;

        try {
            trackFile = trackService.resolveTrackFile(id);
        } catch (NotFoundException e) {
            ServerLogger.warn("Track file requested: id=" + id + ", " + e.getMessage());
            sendJson(exchange, 404, error(e.getMessage()));
            return;
        }

        Track track = trackFile.track();
        Path file = trackFile.path();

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

        try {
            Track saved = trackService.createTrack(track);
            sendJson(exchange, 201, GSON.toJson(saved));
        } catch (ValidationException e) {
            logBadRequest(exchange, e.getMessage(), body);
            sendJson(exchange, 400, error(e.getMessage()));
        }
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

        try {
            Track saved = trackService.uploadTrack(
                    title, artist, album, durationSeconds, originalFileName, fileBytes);
            sendJson(exchange, 201, GSON.toJson(saved));
        } catch (ValidationException e) {
            ServerLogger.warn("POST /tracks/upload 400: " + e.getMessage());
            sendJson(exchange, 400, error(e.getMessage()));
        }
    }

    private static void handleDeleteTrack(HttpExchange exchange) throws IOException {
        Long id = extractId(exchange);

        if (id == null) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            logBadRequest(exchange, "Missing or invalid track id", body);
            sendJson(exchange, 400, error("Missing or invalid track id"));
            return;
        }

        try {
            trackService.deleteTrack(id);
        } catch (NotFoundException e) {
            ServerLogger.warn("Track not found for delete: id=" + id);
            sendJson(exchange, 404, error(e.getMessage()));
            return;
        }

        exchange.sendResponseHeaders(204, -1);
        exchange.close();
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
        sendJson(exchange, 200, GSON.toJson(playlistService.getAllPlaylists()));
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

        try {
            Playlist saved = playlistService.createPlaylist(playlist);
            sendJson(exchange, 201, GSON.toJson(saved));
        } catch (ValidationException e) {
            logBadRequest(exchange, e.getMessage(), body);
            sendJson(exchange, 400, error(e.getMessage()));
        }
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

        try {
            playlistService.deletePlaylist(id);
        } catch (NotFoundException e) {
            ServerLogger.warn("Playlist not found for delete: id=" + id);
            sendJson(exchange, 404, error(e.getMessage()));
            return;
        }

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
