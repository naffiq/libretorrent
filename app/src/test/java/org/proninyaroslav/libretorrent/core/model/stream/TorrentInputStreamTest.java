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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class TorrentInputStreamTest {
    private static final int PIECE = 1000;

    @Test(timeout = 20000)
    public void readsFileThatSharesPiecesWithNeighbours() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 2500, 4321, 700);
             var is = new TorrentInputStream(torrent.session, torrent.stream)) {
            torrent.finishAll();
            assertArrayEquals(torrent.file(0, 4321), is.readAllBytes());
            assertEquals(TorrentInputStream.EOF, is.read());
        }
    }

    @Test(timeout = 20000)
    public void endOfFileOnPieceBoundaryDoesNotWaitForNextPiece() throws Exception {
        /* The file takes exactly the pieces 0..2 */
        try (var torrent = new FakeTorrent(PIECE, 0, 3 * PIECE, 2 * PIECE);
             var is = new TorrentInputStream(torrent.session, torrent.stream)) {
            torrent.finish(0, 1, 2);
            assertArrayEquals(torrent.file(0, 3 * PIECE), is.readAllBytes());
        }
    }

    @Test(timeout = 20000)
    public void readsFromAnyPosition() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 300, 2700, 0)) {
            torrent.finishAll();
            for (int from = 0; from < 2700; from += 1) {
                if (from % 97 != 0 && Math.abs(from % PIECE - (PIECE - 300)) > 2) {
                    continue;
                }
                try (var is = new TorrentInputStream(torrent.session, torrent.stream)) {
                    assertEquals(from, is.skip(from));
                    assertArrayEquals("from " + from, torrent.file(from, 2700), is.readAllBytes());
                }
            }
        }
    }

    @Test(timeout = 20000)
    public void waitsForPieceAndTellsPosition() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 0, 5 * PIECE, 0);
             var is = new TorrentInputStream(torrent.session, torrent.stream)) {
            is.skip(3 * PIECE + 10);
            var data = readAsync(is, 50);
            waitForPosition(torrent, is, 3);
            torrent.finish(0, 1);
            assertFalse(data.isDone());
            torrent.finish(3);
            assertArrayEquals(torrent.file(3 * PIECE + 10, 3 * PIECE + 60), data.get(5, TimeUnit.SECONDS));
        }
    }

    @Test(timeout = 20000)
    public void waitingReaderDoesNotBlockAnotherOne() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 0, 5 * PIECE, 0);
             var blocked = new TorrentInputStream(torrent.session, torrent.stream);
             var is = new TorrentInputStream(torrent.session, torrent.stream)) {
            readAsync(blocked, 10);
            waitForPosition(torrent, blocked, 0);
            torrent.finish(4);
            is.skip(4 * PIECE);
            assertArrayEquals(torrent.file(4 * PIECE, 5 * PIECE), is.readAllBytes());
        }
    }

    @Test(timeout = 20000)
    public void closeInterruptsWaitingAndReleasesPieces() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 0, 5 * PIECE, 0)) {
            var is = new TorrentInputStream(torrent.session, torrent.stream);
            var data = readAsync(is, 10);
            waitForPosition(torrent, is, 0);
            is.close();
            assertThrows(Exception.class, () -> data.get(5, TimeUnit.SECONDS));
            assertTrue(torrent.positions.isEmpty());
            assertTrue(torrent.listeners.isEmpty());
            assertThrows(IOException.class, is::read);
        }
    }

    @Test(timeout = 20000)
    public void readErrorIsNotReturnedAsData() throws Exception {
        try (var torrent = new FakeTorrent(PIECE, 0, 2 * PIECE, 0);
             var is = new TorrentInputStream(torrent.session, torrent.stream)) {
            torrent.brokenPieces.add(0);
            torrent.finishAll();
            assertThrows(IOException.class, () -> is.read(new byte[10]));
        }
    }

    private static CompletableFuture<byte[]> readAsync(TorrentInputStream is, int len) {
        var result = new CompletableFuture<byte[]>();
        new Thread(() -> {
            try {
                result.complete(is.readNBytes(len));
            } catch (Throwable e) {
                result.completeExceptionally(e);
            }
        }).start();

        return result;
    }

    private static void waitForPosition(FakeTorrent torrent, TorrentInputStream is, int piece) throws Exception {
        while (!Integer.valueOf(piece).equals(torrent.positions.get(is))) {
            Thread.sleep(5);
        }
    }
}
