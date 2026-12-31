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
import java.util.LinkedHashSet;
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
    static final int TAIL_POSITION = 2;
    static final int FIRST_DEADLINE = 500; /* ms */
    static final int DEADLINE_STEP = 250; /* ms */
    static final int OTHER_READERS_DELAY = 1000; /* ms */
    static final int TOP_PRIORITY = 7;

    public interface PieceControl {
        boolean havePiece(int piece);

        int getPriority(int piece);

        void setPriority(int piece, int priority);

        void setDeadline(int piece, int deadlineMs);

        void resetDeadline(int piece);

        void clearDeadlines();
    }

    private final PieceControl control;
    private final Map<Object, Set<Integer>> windows = new HashMap<>();
    /* Priorities that the urgent pieces had before streaming */
    private final Map<Integer, Integer> originalPriorities = new HashMap<>();
    /* Priorities that they have now, only for the pieces with a deadline */
    private final Map<Integer, Integer> currentPriorities = new HashMap<>();
    private final BitSet finished = new BitSet();

    public StreamPieceScheduler(@NonNull PieceControl control) {
        this.control = control;
    }

    public synchronized void moveTo(@NonNull Object reader, @NonNull TorrentStream stream, int piece) {
        var old = windows.get(reader);
        var wanted = missingPieces(stream, piece);
        int tail = stream.lastFilePiece;
        boolean needTail = old == null ? piece == stream.firstFilePiece : old.contains(tail);
        if (needTail && !wanted.contains(tail) && isMissing(tail)) {
            wanted.add(Math.min(TAIL_POSITION, wanted.size()), tail);
        }
        windows.put(reader, new LinkedHashSet<>(wanted));

        if (old == null) {
            /*
             * A new reader is a start of playback or a seek. libtorrent cancels the requests that
             * are already in flight only if there were no deadlines before, otherwise the new
             * pieces would wait in the queue behind them.
             */
            control.clearDeadlines();
            currentPriorities.clear();
        } else {
            dropUnused(old);
        }
        updatePieces(windows.get(reader), 0);
        for (var entry : windows.entrySet()) {
            if (entry.getKey() != reader) {
                updatePieces(entry.getValue(), OTHER_READERS_DELAY);
            }
        }
    }

    /*
     * The deadlines are only a part of the job: a peer is free to take any piece among those with
     * the same priority, so it also has to decrease with the distance from the position.
     */
    private void updatePieces(Set<Integer> pieces, int delay) {
        int i = 0;
        for (int p : pieces) {
            int priority = i < 2 ? TOP_PRIORITY : i < 5 ? TOP_PRIORITY - 1 : TOP_PRIORITY - 2;
            var current = currentPriorities.get(p);
            if (current == null) {
                if (!originalPriorities.containsKey(p)) {
                    originalPriorities.put(p, control.getPriority(p));
                }
                control.setDeadline(p, delay + FIRST_DEADLINE + i * DEADLINE_STEP);
            }
            if (current == null || current < priority) {
                control.setPriority(p, priority);
                currentPriorities.put(p, priority);
            }
            i++;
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
            currentPriorities.remove(p);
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
