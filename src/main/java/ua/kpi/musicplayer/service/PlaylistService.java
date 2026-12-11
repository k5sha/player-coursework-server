package ua.kpi.musicplayer.service;

import ua.kpi.musicplayer.ServerLogger;
import ua.kpi.musicplayer.model.Playlist;
import ua.kpi.musicplayer.repository.PlaylistRepository;

import java.util.ArrayList;
import java.util.List;

public class PlaylistService {
    private final PlaylistRepository repository;

    public PlaylistService(PlaylistRepository repository) {
        this.repository = repository;
    }

    public List<Playlist> getAllPlaylists() {
        return repository.findAll();
    }

    public Playlist createPlaylist(Playlist playlist) {
        if (playlist == null) {
            throw new ValidationException("Request body is empty");
        }

        if (isBlank(playlist.getName())) {
            throw new ValidationException("Field name is required");
        }

        if (playlist.getLocations() == null) {
            playlist.setLocations(new ArrayList<>());
        }

        return repository.save(playlist);
    }

    public void deletePlaylist(long id) {
        if (!repository.deleteById(id)) {
            throw new NotFoundException("Playlist not found");
        }

        ServerLogger.info("Playlist deleted: id=" + id);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
