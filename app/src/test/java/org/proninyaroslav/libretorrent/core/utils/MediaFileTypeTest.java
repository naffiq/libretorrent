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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class MediaFileTypeTest {
    @Test
    public void recognizesMediaByExtension() {
        assertEquals(MediaFileType.VIDEO, MediaFileType.of("Some.Movie.2026.MKV"));
        assertEquals(MediaFileType.VIDEO, MediaFileType.of("clip.mp4"));
        assertEquals(MediaFileType.AUDIO, MediaFileType.of("01 - track.flac"));
    }

    @Test
    public void ignoresOtherFiles() {
        assertNull(MediaFileType.of("movie.srt"));
        assertNull(MediaFileType.of("mp4"));
        assertNull(MediaFileType.of("movie.mkv.part"));
        assertNull(MediaFileType.of(""));
    }
}
