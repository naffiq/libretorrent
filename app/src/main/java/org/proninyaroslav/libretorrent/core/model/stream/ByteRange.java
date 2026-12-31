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

package org.proninyaroslav.libretorrent.core.model.stream;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/*
 * A single range of the HTTP Range header (RFC 9110). Both positions are inclusive.
 */

record ByteRange(long start, long end) {
    private static final String UNIT = "bytes=";

    /*
     * Returns null if the header is missing, malformed or has several ranges,
     * in this case the whole file should be sent. The range isn't satisfiable
     * if its start is outside of the file.
     */
    @Nullable
    static ByteRange parse(@Nullable String header, long fileSize) {
        if (header == null || !header.startsWith(UNIT)) {
            return null;
        }
        var range = header.substring(UNIT.length()).trim();
        int minus = range.indexOf('-');
        if (minus < 0 || range.indexOf(',') >= 0) {
            return null;
        }
        var first = range.substring(0, minus).trim();
        var last = range.substring(minus + 1).trim();
        try {
            if (first.isEmpty()) {
                /* The last N bytes */
                long suffix = Long.parseLong(last);

                return suffix <= 0
                        ? new ByteRange(fileSize, fileSize - 1)
                        : new ByteRange(Math.max(0, fileSize - suffix), fileSize - 1);
            }
            long start = Long.parseLong(first);
            long end = last.isEmpty() ? fileSize - 1 : Long.parseLong(last);
            if (start < 0 || end < start && !last.isEmpty()) {
                return null;
            }

            return new ByteRange(start, Math.min(end, fileSize - 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    boolean isSatisfiable(long fileSize) {
        return start < fileSize;
    }

    long length() {
        return end - start + 1;
    }

    @NonNull
    String contentRange(long fileSize) {
        return "bytes " + start + "-" + end + "/" + fileSize;
    }
}
