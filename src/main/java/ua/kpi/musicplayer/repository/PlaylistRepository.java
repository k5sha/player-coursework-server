package ua.kpi.musicplayer.repository;

import ua.kpi.musicplayer.ServerLogger;
import ua.kpi.musicplayer.model.Playlist;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PlaylistRepository {
    private final Database database;

    public PlaylistRepository(Database database) {
        this.database = database;
    }

    public Playlist save(Playlist playlist) {
        String name = playlist.getName() == null ? null : playlist.getName().trim();

        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Playlist name is required");
        }

        List<String> locations = playlist.getLocations() == null
                ? List.of()
                : playlist.getLocations();

        try (Connection connection = database.connect()) {
            connection.setAutoCommit(false);

            try {
                long playlistId = upsertPlaylist(connection, name);
                int linkedTracks = replacePlaylistTracks(connection, playlistId, locations);
                List<String> savedLocations = loadLocations(connection, playlistId);

                connection.commit();

                playlist.setId(playlistId);
                playlist.setName(name);
                playlist.setLocations(savedLocations);

                ServerLogger.info("Playlist saved: id=" + playlistId + ", name=" + name
                        + ", tracks=" + linkedTracks);
                return playlist;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw new RuntimeException("Failed to save playlist", e);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save playlist", e);
        }
    }

    private long upsertPlaylist(Connection connection, String name) throws SQLException {
        String findSql = "SELECT id FROM playlists WHERE name = ? LIMIT 1";

        try (PreparedStatement statement = connection.prepareStatement(findSql)) {
            statement.setString(1, name);

            try (ResultSet resultSet = statement.executeQuery()) {
                if (resultSet.next()) {
                    return resultSet.getLong("id");
                }
            }
        }

        String insertSql = "INSERT INTO playlists (name) VALUES (?)";

        try (PreparedStatement statement = connection.prepareStatement(
                insertSql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, name);
            statement.executeUpdate();

            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }

        throw new SQLException("Failed to create playlist, no generated id");
    }

    private int replacePlaylistTracks(Connection connection, long playlistId,
                                      List<String> locations) throws SQLException {
        String deleteSql = "DELETE FROM playlist_tracks WHERE playlist_id = ?";

        try (PreparedStatement statement = connection.prepareStatement(deleteSql)) {
            statement.setLong(1, playlistId);
            statement.executeUpdate();
        }

        String findTrackSql = "SELECT id FROM tracks WHERE location = ? ORDER BY id LIMIT 1";
        String insertSql = """
                INSERT INTO playlist_tracks (playlist_id, track_id, position)
                VALUES (?, ?, ?)
                """;
        Set<Long> linkedTracks = new HashSet<>();
        int position = 0;

        try (PreparedStatement findStatement = connection.prepareStatement(findTrackSql);
             PreparedStatement insertStatement = connection.prepareStatement(insertSql)) {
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

    private List<String> loadLocations(Connection connection, long playlistId) throws SQLException {
        String sql = """
                SELECT t.location
                FROM playlist_tracks pt
                JOIN tracks t ON t.id = pt.track_id
                WHERE pt.playlist_id = ?
                ORDER BY pt.position
                """;
        List<String> locations = new ArrayList<>();

        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, playlistId);

            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    locations.add(resultSet.getString("location"));
                }
            }
        }

        return locations;
    }

    public List<Playlist> findAll() {
        String sql = """
                SELECT p.id AS playlist_id, p.name AS playlist_name, t.location
                FROM playlists p
                LEFT JOIN playlist_tracks pt ON pt.playlist_id = p.id
                LEFT JOIN tracks t ON t.id = pt.track_id
                ORDER BY p.id, pt.position
                """;
        Map<Long, Playlist> playlists = new LinkedHashMap<>();

        try (Connection connection = database.connect();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                long playlistId = resultSet.getLong("playlist_id");
                Playlist playlist = playlists.get(playlistId);

                if (playlist == null) {
                    playlist = new Playlist();
                    playlist.setId(playlistId);
                    playlist.setName(resultSet.getString("playlist_name"));
                    playlists.put(playlistId, playlist);
                }

                String location = resultSet.getString("location");

                if (location != null) {
                    playlist.getLocations().add(location);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load playlists", e);
        }

        return new ArrayList<>(playlists.values());
    }

    public boolean deleteById(long id) {
        String sql = "DELETE FROM playlists WHERE id = ?";

        try (Connection connection = database.connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete playlist", e);
        }
    }
}
