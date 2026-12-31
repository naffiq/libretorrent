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

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/*
 * Decides which pieces of a torrent are urgent while its files are being streamed.
 *
 * Every reader (one HTTP connection of a media player) has a window of missing pieces
 * that starts at its read position. The window follows the reader: after a seek the pieces
 * around the old position lose their deadline, so all bandwidth goes to the new position.
 */

public class StreamPieceScheduler {
    static final long READ_AHEAD_BYTES = 16 * 1024 * 1024;
    static final int MIN_WINDOW_PIECES = 5;
    static final int MAX_WINDOW_PIECES = 64;
    /* How far to look for missing pieces when everything near the position is downloaded */
    static final int MAX_SCAN_PIECES = 512;
    /* Many containers keep their index at the end of the file */
    static final int TAIL_PIECES = 2;
    static final int FIRST_DEADLINE = 500; /* ms */
    static final int DEADLINE_STEP = 250; /* ms */

    public interface PieceControl {
        boolean havePiece(int piece);

        int getPriority(int piece);

        void setPriority(int piece, int priority);

        /* Must also raise the piece priority, as libtorrent does */
        void setDeadline(int piece, int deadlineMs);

        void resetDeadline(int piece);
    }

    private final PieceControl control;
    private final Map<Object, Set<Integer>> windows = new HashMap<>();
    /* Priorities that the urgent pieces had before streaming */
    private final Map<Integer, Integer> originalPriorities = new HashMap<>();
    private final BitSet finished = new BitSet();

    public StreamPieceScheduler(@NonNull PieceControl control) {
        this.control = control;
    }

    public synchronized void moveTo(@NonNull Object reader, @NonNull TorrentStream stream, int piece) {
        var wanted = missingPieces(stream, piece);
        var old = windows.put(reader, new HashSet<>(wanted));

        for (int i = 0; i < wanted.size(); i++) {
            int p = wanted.get(i);
            /* Each piece is touched once, moving a deadline forward would only delay it */
            if (!originalPriorities.containsKey(p)) {
                originalPriorities.put(p, control.getPriority(p));
                control.setDeadline(p, FIRST_DEADLINE + i * DEADLINE_STEP);
            } else if (i == 0) {
                /* The reader waits for this one right now */
                control.setDeadline(p, FIRST_DEADLINE);
            }
        }

        if (old != null) {
            dropUnused(old);
        }
    }

    public synchronized void release(@NonNull Object reader) {
        var old = windows.remove(reader);
        if (old != null) {
            dropUnused(old);
        }
        if (windows.isEmpty()) {
            /* Pieces can disappear between sessions, e.g. after a recheck */
            finished.clear();
        }
    }

    private List<Integer> missingPieces(TorrentStream stream, int start) {
        var missing = new ArrayList<Integer>();
        int size = windowSize(stream.pieceLength);
        int end = (int) Math.min(stream.lastFilePiece, (long) start + MAX_SCAN_PIECES - 1);
        for (int p = start; p <= end && missing.size() < size; p++) {
            if (isMissing(p)) {
                missing.add(p);
            }
        }
        if (start == stream.firstFilePiece) {
            int tail = Math.max(start, stream.lastFilePiece - TAIL_PIECES + 1);
            for (int p = tail; p <= stream.lastFilePiece; p++) {
                if (!missing.contains(p) && isMissing(p)) {
                    /* Right after the first piece */
                    missing.add(Math.min(1, missing.size()), p);
                }
            }
        }

        return missing;
    }

    static int windowSize(int pieceLength) {
        long pieces = (READ_AHEAD_BYTES + pieceLength - 1) / pieceLength;

        return (int) Math.max(MIN_WINDOW_PIECES, Math.min(MAX_WINDOW_PIECES, pieces));
    }

    private boolean isMissing(int piece) {
        if (finished.get(piece)) {
            return false;
        }
        if (control.havePiece(piece)) {
            finished.set(piece);
            return false;
        }

        return true;
    }

    private void dropUnused(Set<Integer> pieces) {
        for (int p : pieces) {
            if (isUsed(p)) {
                continue;
            }
            var priority = originalPriorities.remove(p);
            if (priority != null && isMissing(p)) {
                control.resetDeadline(p);
                control.setPriority(p, priority);
            }
        }
    }

    private boolean isUsed(int piece) {
        for (var window : windows.values()) {
            if (window.contains(piece)) {
                return true;
            }
        }

        return false;
    }
}
