package ua.kpi.musicplayer;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ua.kpi.musicplayer.model.Playlist;
import ua.kpi.musicplayer.model.Track;
import ua.kpi.musicplayer.repository.PlaylistRepository;
import ua.kpi.musicplayer.repository.TrackRepository;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class Main {
    private static final int PORT = 8080;
    private static final String DB_PATH = "tracks.db";

    private static final Gson GSON = new Gson();
    private static final TrackRepository REPOSITORY = new TrackRepository(DB_PATH);
    private static final PlaylistRepository PLAYLIST_REPOSITORY = new PlaylistRepository(DB_PATH);

    public static void main(String[] args) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);

        server.createContext("/health", Main::handleHealth);
        server.createContext("/tracks", Main::handleTracks);
        server.createContext("/playlists", Main::handlePlaylists);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));

        server.start();
        ServerLogger.info("Server started: http://localhost:" + PORT);
    }

    private static void handleHealth(HttpExchange exchange) throws IOException {
        sendJson(exchange, 200, "{\"status\":\"ok\"}");
    }

    private static void handleTracks(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        ServerLogger.info(method + " " + exchange.getRequestURI());

        try {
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
        List<Track> tracks = REPOSITORY.findAll();
        sendJson(exchange, 200, GSON.toJson(tracks));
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

        Track saved = REPOSITORY.save(track);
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

        if (REPOSITORY.deleteById(id)) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        } else {
            sendJson(exchange, 404, error("Track not found"));
        }
    }

    private static void handlePlaylists(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        ServerLogger.info(method + " " + exchange.getRequestURI());

        try {
            switch (method) {
                case "GET" -> handleGetPlaylists(exchange);
                case "POST" -> handleCreatePlaylist(exchange);
                default -> sendJson(exchange, 405, error("Method not allowed"));
            }
        } catch (Exception e) {
            ServerLogger.error("Request failed: " + e.getMessage());
            sendJson(exchange, 500, error("Internal server error"));
        }
    }

    private static void handleGetPlaylists(HttpExchange exchange) throws IOException {
        List<Playlist> playlists = PLAYLIST_REPOSITORY.findAll();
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

        Playlist saved = PLAYLIST_REPOSITORY.save(playlist);
        ServerLogger.info("Playlist saved: id=" + saved.getId() + ", name=" + saved.getName()
                + ", tracks=" + saved.getLocations().size());
        sendJson(exchange, 201, GSON.toJson(saved));
    }

    /**
     * Supports both DELETE /tracks/5 and DELETE /tracks?id=5.
     */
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
