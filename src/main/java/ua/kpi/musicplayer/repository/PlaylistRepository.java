package ua.kpi.musicplayer.repository;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import ua.kpi.musicplayer.ServerLogger;
import ua.kpi.musicplayer.model.Playlist;

import java.lang.reflect.Type;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class PlaylistRepository {
    private static final Gson GSON = new Gson();
    private static final Type LOCATIONS_TYPE = new TypeToken<List<String>>() {
    }.getType();

    private final String dbUrl;

    public PlaylistRepository(String dbPath) {
        this.dbUrl = "jdbc:sqlite:" + dbPath;
        createTable();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(dbUrl);
    }

    private void createTable() {
        String sql = """
                CREATE TABLE IF NOT EXISTS playlists (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL,
                    locations TEXT NOT NULL
                )
                """;

        try (Connection connection = connect();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create playlists table", e);
        }
    }

    public Playlist save(Playlist playlist) {
        Long existingId = findIdByName(playlist.getName());

        if (existingId != null) {
            String sql = "UPDATE playlists SET locations = ? WHERE id = ?";

            try (Connection connection = connect();
                 PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, GSON.toJson(playlist.getLocations()));
                statement.setLong(2, existingId);
                statement.executeUpdate();

                playlist.setId(existingId);
                ServerLogger.info("Playlist updated: id=" + existingId + ", name=" + playlist.getName()
                        + ", tracks=" + playlist.getLocations().size());
                return playlist;
            } catch (SQLException e) {
                throw new RuntimeException("Failed to update playlist", e);
            }
        }

        String sql = "INSERT INTO playlists (name, locations) VALUES (?, ?)";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, playlist.getName());
            statement.setString(2, GSON.toJson(playlist.getLocations()));
            statement.executeUpdate();

            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    playlist.setId(keys.getLong(1));
                }
            }

            ServerLogger.info("Playlist created: id=" + playlist.getId() + ", name=" + playlist.getName()
                    + ", tracks=" + playlist.getLocations().size());
            return playlist;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save playlist", e);
        }
    }

    private Long findIdByName(String name) {
        String sql = "SELECT id FROM playlists WHERE name = ? LIMIT 1";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);

            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? resultSet.getLong("id") : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find playlist by name", e);
        }
    }

    public List<Playlist> findAll() {
        String sql = "SELECT id, name, locations FROM playlists ORDER BY id";
        List<Playlist> playlists = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                Playlist playlist = new Playlist();
                playlist.setId(resultSet.getLong("id"));
                playlist.setName(resultSet.getString("name"));
                playlist.setLocations(GSON.fromJson(resultSet.getString("locations"), LOCATIONS_TYPE));
                playlists.add(playlist);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load playlists", e);
        }

        return playlists;
    }

    public boolean deleteById(long id) {
        String sql = "DELETE FROM playlists WHERE id = ?";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete playlist", e);
        }
    }
}
