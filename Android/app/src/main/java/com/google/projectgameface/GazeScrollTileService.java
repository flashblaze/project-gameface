package com.google.projectgameface;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile that switches {@link GazeScrollService} on and off. */
public class GazeScrollTileService extends TileService {

    @Override
    public void onStartListening() {
        refresh();
    }

    @Override
    public void onClick() {
        if (GazeScrollService.isConnected()) {
            GazeScrollService.setActive(!GazeScrollService.isActive());
            refresh();
            return;
        }
        // Only the user can enable an accessibility service, so take them to where that is done.
        Intent settings = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, settings, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(settings);
        }
    }

    private void refresh() {
        Tile tile = getQsTile();
        boolean on = GazeScrollService.isActive();
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(
                !GazeScrollService.isConnected() ? "Needs accessibility" : on ? "On" : "Off");
        }
        tile.updateTile();
    }
}
