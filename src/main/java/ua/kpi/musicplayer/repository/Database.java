package ua.kpi.musicplayer.repository;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import ua.kpi.musicplayer.ServerLogger;

import java.lang.reflect.Type;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Database {

    private static final Gson GSON = new Gson();
    private static final Type LOCATIONS_TYPE = new TypeToken<List<String>>() {
    }.getType();

    private final String dbUrl;

    public Database(String dbPath) {
        this.dbUrl = "jdbc:sqlite:" + dbPath;
    }

    public Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(dbUrl);

        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute("PRAGMA synchronous = NORMAL");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }

        return connection;
    }

    public void initialize() {
        configureJournal();

        try (Connection connection = connect()) {
            connection.setAutoCommit(false);

            try {
                createTracksTable(connection);
                addFileNameColumnIfMissing(connection);
                ensurePlaylistsSchema(connection);
                createPlaylistTracksTable(connection);
                createIndexes(connection);
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw new RuntimeException("Failed to initialize database schema", e);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to initialize database schema", e);
        }
    }

    private void configureJournal() {
        try (Connection connection = DriverManager.getConnection(dbUrl);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 5000");
            statement.execute("PRAGMA journal_mode = WAL");
            statement.execute("PRAGMA synchronous = NORMAL");
        } catch (SQLException e) {
            throw new RuntimeException("Failed to configure database journal", e);
        }
    }

    private void createTracksTable(Connection connection) throws SQLException {
        String sql = """
                CREATE TABLE IF NOT EXISTS tracks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT,
                    duration_seconds INTEGER NOT NULL,
                    location TEXT NOT NULL,
                    file_name TEXT
                )
                """;

        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void addFileNameColumnIfMissing(Connection connection) throws SQLException {
        if (columnsOf(connection, "tracks").contains("file_name")) {
            return;
        }

        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE tracks ADD COLUMN file_name TEXT");
        }
    }

    private void ensurePlaylistsSchema(Connection connection) throws SQLException {
        if (!tableExists(connection, "playlists")) {
            createPlaylistsTable(connection);
            return;
        }

        if (!columnsOf(connection, "playlists").contains("locations")) {
            return;
        }

        migratePlaylistsFromJson(connection);
    }

    private void createPlaylistsTable(Connection connection) throws SQLException {
        String sql = """
                CREATE TABLE IF NOT EXISTS playlists (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE
                )
                """;

        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void createPlaylistTracksTable(Connection connection) throws SQLException {
        String sql = """
                CREATE TABLE IF NOT EXISTS playlist_tracks (
                    playlist_id INTEGER NOT NULL,
                    track_id INTEGER NOT NULL,
                    position INTEGER NOT NULL,
                    PRIMARY KEY (playlist_id, track_id),
                    UNIQUE (playlist_id, position),
                    FOREIGN KEY (playlist_id) REFERENCES playlists(id) ON DELETE CASCADE,
                    FOREIGN KEY (track_id) REFERENCES tracks(id) ON DELETE CASCADE
                )
                """;

        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private void createIndexes(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(
                    "CREATE INDEX IF NOT EXISTS idx_tracks_location ON tracks(location)");
            statement.execute(
                    "CREATE INDEX IF NOT EXISTS idx_tracks_file_name ON tracks(file_name)");
            statement.execute(
                    "CREATE INDEX IF NOT EXISTS idx_playlist_tracks_track "
                            + "ON playlist_tracks(track_id)");
        }
    }

    private void migratePlaylistsFromJson(Connection connection) throws SQLException {
        List<LegacyPlaylist> legacyPlaylists = readLegacyPlaylists(connection);

        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS playlists_legacy");
            statement.execute("DROP TABLE IF EXISTS playlist_tracks");
            statement.execute("ALTER TABLE playlists RENAME TO playlists_legacy");
        }

        createPlaylistsTable(connection);
        createPlaylistTracksTable(connection);

        Map<String, Long> idByName = new HashMap<>();
        int migratedLinks = 0;

        for (LegacyPlaylist legacy : legacyPlaylists) {
            Long playlistId = idByName.get(legacy.name());

            if (playlistId == null) {
                playlistId = insertPlaylist(connection, legacy.id(), legacy.name());
                idByName.put(legacy.name(), playlistId);
            }

            migratedLinks += insertPlaylistTracks(connection, playlistId, legacy.locations());
        }

        try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE playlists_legacy");
        }

        ServerLogger.info("Database schema migrated from JSON locations: playlists="
                + idByName.size() + ", playlist_tracks=" + migratedLinks);
    }

    private List<LegacyPlaylist> readLegacyPlaylists(Connection connection) throws SQLException {
        List<LegacyPlaylist> playlists = new ArrayList<>();
        String sql = "SELECT id, name, locations FROM playlists ORDER BY id";

        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                playlists.add(new LegacyPlaylist(
                        resultSet.getLong("id"),
                        resultSet.getString("name"),
                        parseLocations(resultSet.getString("locations"))
                ));
            }
        }

        return playlists;
    }

    private List<String> parseLocations(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }

        try {
            List<String> locations = GSON.fromJson(json, LOCATIONS_TYPE);
            return locations == null ? List.of() : locations;
        } catch (JsonParseException e) {
            ServerLogger.warn("Skipped malformed playlist locations JSON: " + e.getMessage());
            return List.of();
        }
    }

    private long insertPlaylist(Connection connection, long id, String name) throws SQLException {
        String sql = "INSERT INTO playlists (id, name) VALUES (?, ?)";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            statement.setString(2, name);
            statement.executeUpdate();
        }

        return id;
    }

    private int insertPlaylistTracks(Connection connection, long playlistId,
                                     List<String> locations) throws SQLException {
        String findTrack = "SELECT id FROM tracks WHERE location = ? ORDER BY id LIMIT 1";
        String insertLink = """
                INSERT INTO playlist_tracks (playlist_id, track_id, position)
                VALUES (?, ?, ?)
                """;
        Set<Long> linkedTracks = new HashSet<>();
        int position = 0;

        try (PreparedStatement findStatement = connection.prepareStatement(findTrack);
             PreparedStatement insertStatement = connection.prepareStatement(insertLink)) {
            for (String location : locations) {
                if (location == null || location.isBlank()) {
                    continue;
                }

                Long trackId = findTrackId(findStatement, location);

                if (trackId == null) {
                    ServerLogger.warn("Playlist item skipped, track not found: playlistId="
                            + playlistId + ", location=" + location);
                    continue;
                }

                if (!linkedTracks.add(trackId)) {
                    continue;
                }

                insertStatement.setLong(1, playlistId);
                insertStatement.setLong(2, trackId);
                insertStatement.setInt(3, position++);
                insertStatement.executeUpdate();
            }
        }

        return position;
    }

    private Long findTrackId(PreparedStatement statement, String location) throws SQLException {
        statement.setString(1, location);

        try (ResultSet resultSet = statement.executeQuery()) {
            return resultSet.next() ? resultSet.getLong("id") : null;
        }
    }

    private boolean tableExists(Connection connection, String tableName) throws SQLException {
        String sql = "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?";

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, tableName);

            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }

    private Set<String> columnsOf(Connection connection, String tableName) throws SQLException {
        Set<String> columns = new HashSet<>();
        String sql = "PRAGMA table_info(" + tableName + ")";

        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                columns.add(resultSet.getString("name"));
            }
        }

        return columns;
    }

    private record LegacyPlaylist(long id, String name, List<String> locations) {
    }
}
