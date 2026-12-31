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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class StreamPieceSchedulerTest {
    private static final int TOP = 7;
    private static final int NORMAL = 4;
    private static final int MB = 1024 * 1024;

    private final FakeControl control = new FakeControl();
    private final StreamPieceScheduler scheduler = new StreamPieceScheduler(control);
    /* Pieces 10..109, 4 MiB each, so the window is 5 pieces */
    private final TorrentStream stream = stream(10, 109, 4 * MB);

    @Test
    public void windowStartsAtPositionAndIncludesTail() {
        scheduler.moveTo("a", stream, 10);
        assertEquals(Set.of(10, 11, 12, 13, 14, 108, 109), control.deadlines.keySet());
        for (int p : control.deadlines.keySet()) {
            assertTrue(control.deadlines.get(10) <= control.deadlines.get(p));
        }
        assertTrue(control.deadlines.get(109) < control.deadlines.get(12));
    }

    @Test
    public void windowSkipsDownloadedPieces() {
        control.have.addAll(Set.of(51, 52));
        scheduler.moveTo("a", stream, 50);
        assertEquals(Set.of(50, 53, 54, 55, 56), control.deadlines.keySet());
    }

    @Test
    public void windowStopsAtEndOfFile() {
        scheduler.moveTo("a", stream, 108);
        assertEquals(Set.of(108, 109), control.deadlines.keySet());
    }

    @Test
    public void seekReleasesOldPieces() {
        control.priorities.put(21, 1);
        scheduler.moveTo("a", stream, 20);
        control.finish(20);
        scheduler.moveTo("a", stream, 60);
        assertEquals(Set.of(60, 61, 62, 63, 64), control.deadlines.keySet());
        assertEquals(1, control.getPriority(21));
        assertEquals(NORMAL, control.getPriority(22));
        /* Not touched after download */
        assertEquals(TOP, control.getPriority(20));
    }

    @Test
    public void advancingDoesNotPostponeDeadlines() {
        scheduler.moveTo("a", stream, 20);
        int deadline = control.deadlines.get(22);
        control.finish(20);
        scheduler.moveTo("a", stream, 21);
        assertEquals(Set.of(21, 22, 23, 24, 25), control.deadlines.keySet());
        assertEquals(deadline, (int) control.deadlines.get(22));
    }

    @Test
    public void pieceIsKeptWhileAnotherReaderNeedsIt() {
        scheduler.moveTo("a", stream, 20);
        scheduler.moveTo("b", stream, 22);
        scheduler.release("a");
        assertEquals(Set.of(22, 23, 24, 25, 26), control.deadlines.keySet());
        scheduler.release("b");
        assertTrue(control.deadlines.isEmpty());
        assertEquals(NORMAL, control.getPriority(22));
    }

    @Test
    public void releaseOfUnknownReaderDoesNothing() {
        scheduler.release("a");
        assertTrue(control.deadlines.isEmpty());
    }

    @Test
    public void lostPiecesAreFoundAgainAfterRelease() {
        control.have.add(50);
        scheduler.moveTo("a", stream, 50);
        assertFalse(control.deadlines.containsKey(50));
        scheduler.release("a");
        control.have.remove(50);
        scheduler.moveTo("a", stream, 50);
        assertTrue(control.deadlines.containsKey(50));
    }

    @Test
    public void windowSizeDependsOnPieceLength() {
        assertEquals(64, StreamPieceScheduler.windowSize(16 * 1024));
        assertEquals(16, StreamPieceScheduler.windowSize(MB));
        assertEquals(5, StreamPieceScheduler.windowSize(16 * MB));
    }

    private static TorrentStream stream(int first, int last, int pieceLength) {
        return new TorrentStream("id", 0, first, last, pieceLength,
                (long) first * pieceLength, (long) (last - first + 1) * pieceLength, pieceLength);
    }

    private static class FakeControl implements StreamPieceScheduler.PieceControl {
        final Set<Integer> have = new HashSet<>();
        final Map<Integer, Integer> priorities = new HashMap<>();
        final Map<Integer, Integer> deadlines = new TreeMap<>();

        /* libtorrent forgets the deadline of a downloaded piece */
        void finish(int piece) {
            have.add(piece);
            deadlines.remove(piece);
        }

        @Override
        public boolean havePiece(int piece) {
            return have.contains(piece);
        }

        @Override
        public int getPriority(int piece) {
            return priorities.getOrDefault(piece, NORMAL);
        }

        @Override
        public void setPriority(int piece, int priority) {
            priorities.put(piece, priority);
        }

        @Override
        public void setDeadline(int piece, int deadlineMs) {
            priorities.put(piece, TOP);
            deadlines.put(piece, deadlineMs);
        }

        @Override
        public void resetDeadline(int piece) {
            deadlines.remove(piece);
        }
    }
}
