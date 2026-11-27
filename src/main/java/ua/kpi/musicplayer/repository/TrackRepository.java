package ua.kpi.musicplayer.repository;

import ua.kpi.musicplayer.model.Track;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class TrackRepository {
    private final String dbUrl;

    public TrackRepository(String dbPath) {
        this.dbUrl = "jdbc:sqlite:" + dbPath;
        createTable();
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(dbUrl);
    }

    private void createTable() {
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

        try (Connection connection = connect();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
            addFileNameColumnIfMissing(connection);
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create tracks table", e);
        }
    }

    private void addFileNameColumnIfMissing(Connection connection) throws SQLException {
        boolean exists = false;

        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("PRAGMA table_info(tracks)")) {
            while (resultSet.next()) {
                if ("file_name".equals(resultSet.getString("name"))) {
                    exists = true;
                    break;
                }
            }
        }

        if (!exists) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE tracks ADD COLUMN file_name TEXT");
            }
        }
    }

    public Track save(Track track) {
        String sql = """
                INSERT INTO tracks (title, artist, album, duration_seconds, location, file_name)
                VALUES (?, ?, ?, ?, ?, ?)
                """;

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, track.getTitle());
            statement.setString(2, track.getArtist());
            statement.setString(3, track.getAlbum());
            statement.setInt(4, track.getDurationSeconds());
            statement.setString(5, track.getLocation());
            statement.setString(6, track.getFileName());
            statement.executeUpdate();

            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    track.setId(keys.getLong(1));
                }
            }

            track.setDurationMs(track.getDurationSeconds() * 1000L);
            return track;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save track", e);
        }
    }

    public List<Track> findAll() {
        String sql = "SELECT id, title, artist, album, duration_seconds, location, file_name FROM tracks ORDER BY id";
        List<Track> tracks = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                tracks.add(readTrack(resultSet));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load tracks", e);
        }

        return tracks;
    }

    public boolean existsByFileName(String fileName) {
        String sql = "SELECT 1 FROM tracks WHERE file_name = ? LIMIT 1";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, fileName);

            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to check track by file name", e);
        }
    }

    public Track findById(long id) {
        String sql = "SELECT id, title, artist, album, duration_seconds, location, file_name FROM tracks WHERE id = ?";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);

            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? readTrack(resultSet) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load track", e);
        }
    }

    private Track readTrack(ResultSet resultSet) throws SQLException {
        Track track = new Track();
        track.setId(resultSet.getLong("id"));
        track.setTitle(resultSet.getString("title"));
        track.setArtist(resultSet.getString("artist"));
        track.setAlbum(resultSet.getString("album"));
        track.setDurationSeconds(resultSet.getInt("duration_seconds"));
        track.setLocation(resultSet.getString("location"));
        track.setFileName(resultSet.getString("file_name"));
        return track;
    }

    public boolean deleteById(long id) {
        String sql = "DELETE FROM tracks WHERE id = ?";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            return statement.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete track", e);
        }
    }
}
