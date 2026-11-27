package ua.kpi.musicplayer.model;

import java.util.ArrayList;
import java.util.List;

public class Playlist {
    private long id;
    private String name;
    private List<String> locations = new ArrayList<>();

    public Playlist() {
    }

    public long getId() {
        return id;
    }

    public void setId(long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<String> getLocations() {
        return locations;
    }

    public void setLocations(List<String> locations) {
        this.locations = locations;
    }
}
