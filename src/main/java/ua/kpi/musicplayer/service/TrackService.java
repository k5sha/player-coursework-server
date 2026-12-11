package ua.kpi.musicplayer.service;

import ua.kpi.musicplayer.ServerLogger;
import ua.kpi.musicplayer.model.Track;
import ua.kpi.musicplayer.repository.TrackRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class TrackService {
    private static final List<String> AUDIO_EXTENSIONS =
            List.of(".mp3", ".flac", ".ogg", ".wav", ".aiff", ".aif", ".au");
    private static final String UNKNOWN_ARTIST = "Unknown Artist";

    private final TrackRepository repository;
    private final Path mediaDir;

    public TrackService(TrackRepository repository, Path mediaDir) {
        this.repository = repository;
        this.mediaDir = mediaDir.toAbsolutePath().normalize();
    }

    public void scanMediaDirectory() {
        List<Path> files;

        try (var stream = Files.list(mediaDir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(TrackService::isAudioFile)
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
            track.setArtist(UNKNOWN_ARTIST);
            track.setDurationSeconds(0);
            track.setLocation("media/" + fileName);
            track.setFileName(fileName);

            repository.save(track);
            imported++;
            ServerLogger.info("Media track imported: id=" + track.getId() + ", file=" + fileName);
        }

        ServerLogger.info("Media scan finished: files=" + files.size() + ", imported=" + imported);
    }

    public List<Track> getAllTracks() {
        return repository.findAll();
    }

    public Track createTrack(Track track) {
        if (track == null) {
            throw new ValidationException("Request body is empty");
        }

        if (track.getDurationSeconds() <= 0 && track.getDurationMs() > 0) {
            track.setDurationSeconds((int) (track.getDurationMs() / 1000));
        }

        if (isBlank(track.getLocation()) || track.getDurationSeconds() <= 0) {
            throw new ValidationException("Fields durationSeconds and location are required");
        }

        if (isBlank(track.getTitle())) {
            track.setTitle(fileNameWithoutExtension(track.getLocation()));
        }

        if (isBlank(track.getArtist())) {
            track.setArtist(UNKNOWN_ARTIST);
        }

        return repository.save(track);
    }

    public TrackFile resolveTrackFile(long id) {
        Track track = repository.findById(id);

        if (track == null) {
            throw new NotFoundException("Track not found");
        }

        if (isBlank(track.getFileName())) {
            throw new NotFoundException("Track has no stored file");
        }

        Path file = mediaDir.resolve(track.getFileName()).normalize();

        if (!file.startsWith(mediaDir) || !Files.isRegularFile(file)) {
            throw new NotFoundException("File not found");
        }

        return new TrackFile(track, file);
    }

    public Track uploadTrack(String title, String artist, String album, int durationSeconds,
                             String originalFileName, byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0 || isBlank(originalFileName)) {
            throw new ValidationException("File part 'file' is required");
        }

        String storedName = System.currentTimeMillis() + "_" + sanitizeFileName(originalFileName);
        Path target = mediaDir.resolve(storedName);

        try {
            Files.write(target, fileBytes);
        } catch (IOException e) {
            throw new RuntimeException("Failed to store uploaded file", e);
        }

        Track track = new Track();
        track.setTitle(isBlank(title) ? fileNameWithoutExtension(originalFileName) : title);
        track.setArtist(isBlank(artist) ? UNKNOWN_ARTIST : artist);
        track.setAlbum(isBlank(album) ? null : album);
        track.setDurationSeconds(durationSeconds);
        track.setLocation(originalFileName);
        track.setFileName(storedName);

        try {
            Track saved = repository.save(track);
            ServerLogger.info("Track file uploaded: id=" + saved.getId() + ", file=" + storedName
                    + ", size=" + fileBytes.length);
            return saved;
        } catch (RuntimeException e) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException cleanupError) {
                ServerLogger.error("Failed to clean up uploaded file: file=" + storedName
                        + ", error=" + cleanupError.getMessage());
            }
            throw e;
        }
    }

    public void deleteTrack(long id) {
        Track track = repository.findById(id);

        if (track == null) {
            throw new NotFoundException("Track not found");
        }

        if (!repository.deleteById(id)) {
            throw new NotFoundException("Track not found");
        }

        ServerLogger.info("Track deleted: id=" + id + ", title=" + track.getTitle());
        deleteTrackFile(id, track);
    }

    private void deleteTrackFile(long trackId, Track track) {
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

    private static boolean isAudioFile(Path file) {
        String lower = file.getFileName().toString().toLowerCase();

        for (String extension : AUDIO_EXTENSIONS) {
            if (lower.endsWith(extension)) {
                return true;
            }
        }

        return false;
    }

    private static String sanitizeFileName(String fileName) {
        String clean = stripPath(fileName).replaceAll("[^A-Za-z0-9._-]", "_");
        return clean.isBlank() ? "track" : clean;
    }

    private static String stripPath(String fileName) {
        int slash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
        return slash >= 0 ? fileName.substring(slash + 1) : fileName;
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

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record TrackFile(Track track, Path path) {
    }
}
