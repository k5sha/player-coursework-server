package ua.kpi.musicplayer.model;

public class Track {
    private long id;
    private String title;
    private String artist;
    private String album;
    private int durationSeconds;
    private long durationMs;
    private String location;
    private String fileName;

    public Track() {
    }

    public Track(String title, String artist, String album, int durationSeconds, String location) {
        this.title = title;
        this.artist = artist;
        this.album = album;
        this.location = location;
        setDurationSeconds(durationSeconds);
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getArtist() {
        return artist;
    }

    public void setArtist(String artist) {
        this.artist = artist;
    }

    public String getAlbum() {
        return album;
    }

    public void setAlbum(String album) {
        this.album = album;
    }

    public int getDurationSeconds() {
        return durationSeconds;
    }

    public void setDurationSeconds(int durationSeconds) {
        this.durationSeconds = durationSeconds;
        this.durationMs = durationSeconds * 1000L;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(long durationMs) {
        this.durationMs = durationMs;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getFileName() {
        return fileName;
    }

    public void setFileName(String fileName) {
        this.fileName = fileName;
    }
}
