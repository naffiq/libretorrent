/*
 * Copyright (C) 2026 naffiq (github.com/naffiq)
 *
 * This file is part of LibreTorrent.
 *
 * LibreTorrent is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LibreTorrent is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LibreTorrent.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.proninyaroslav.libretorrent.core.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.Set;

/*
 * MimeTypeMap doesn't know some containers on old Android versions,
 * so media files are recognized by their extension.
 */

public class MediaFileType {
    public static final String VIDEO = "video/*";
    public static final String AUDIO = "audio/*";

    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "3gp", "asf", "avi", "divx", "flv", "m2ts", "m4v", "mkv", "mov", "mp4", "mpeg",
            "mpg", "mts", "ogm", "ogv", "rmvb", "ts", "vob", "webm", "wmv"
    );
    private static final Set<String> AUDIO_EXTENSIONS = Set.of(
            "aac", "ac3", "aiff", "alac", "ape", "dts", "flac", "m4a", "m4b", "mka", "mp3",
            "oga", "ogg", "opus", "wav", "wma", "wv"
    );

    private MediaFileType() {
    }

    /*
     * Returns VIDEO, AUDIO or null if it isn't a media file
     */
    @Nullable
    public static String of(@NonNull String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        var extension = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (VIDEO_EXTENSIONS.contains(extension)) {
            return VIDEO;
        }

        return AUDIO_EXTENSIONS.contains(extension) ? AUDIO : null;
    }
}
