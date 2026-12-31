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
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class TorrentStreamServerTest {
    private static final int PIECE = 1000;
    private static final int SIZE = 5 * PIECE;

    private FakeTorrent torrent;
    private TorrentStreamServer server;

    @Before
    public void setUp() throws Exception {
        torrent = new FakeTorrent(PIECE, 0, SIZE, 0);
        server = new TorrentStreamServer("127.0.0.1", 0, new TorrentStreamServer.Source() {
            @Override
            public TorrentStream getStream(String torrentId, int fileIndex) {
                return FakeTorrent.ID.equals(torrentId) && fileIndex == 0 ? torrent.stream : null;
            }

            @Override
            public TorrentInputStream open(TorrentStream stream) {
                return new TorrentInputStream(torrent.session, stream);
            }
        });
        server.start();
    }

    @After
    public void tearDown() {
        server.stop();
        torrent.close();
    }

    @Test
    public void urlContainsEncodedFileName() {
        assertEquals("http://127.0.0.1:8800/stream/%D0%9A%D0%B8%D0%BD%D0%BE%20%231%3F.mkv?file=3&torrent=abc",
                TorrentStreamServer.makeStreamUrl("127.0.0.1", 8800, "abc", 3, "\u041a\u0438\u043d\u043e #1?.mkv"));
        assertEquals("http://127.0.0.1:8800/stream?file=3&torrent=abc",
                TorrentStreamServer.makeStreamUrl("127.0.0.1", 8800, "abc", 3, null));
    }

    @Test(timeout = 20000)
    public void sendsWholeFile() throws Exception {
        torrent.finishAll();
        var connection = open("movie.mkv", null);
        assertEquals(200, connection.getResponseCode());
        assertEquals(SIZE, connection.getContentLength());
        assertEquals("bytes", connection.getHeaderField("Accept-Ranges"));
        assertEquals("video/x-matroska", connection.getContentType());
        assertArrayEquals(torrent.file(0, SIZE), connection.getInputStream().readAllBytes());
    }

    @Test(timeout = 20000)
    public void sendsRangeOfPartiallyDownloadedFile() throws Exception {
        torrent.finish(4);
        var connection = open(null, "bytes=-" + PIECE);
        assertEquals(206, connection.getResponseCode());
        assertEquals("bytes 4000-4999/5000", connection.getHeaderField("Content-Range"));
        assertArrayEquals(torrent.file(4 * PIECE, SIZE), connection.getInputStream().readAllBytes());
    }

    @Test(timeout = 20000)
    public void rejectsRangeOutsideOfFile() throws Exception {
        var connection = open(null, "bytes=5000-");
        assertEquals(416, connection.getResponseCode());
        assertEquals("bytes */5000", connection.getHeaderField("Content-Range"));
    }

    @Test(timeout = 20000)
    public void unknownFileIsNotFound() throws Exception {
        var url = new URL("http://127.0.0.1:" + server.getListeningPort() + "/stream/a.mkv?file=1&torrent=torrent");
        assertEquals(404, ((HttpURLConnection) url.openConnection()).getResponseCode());
    }

    @Test(timeout = 20000)
    public void headDoesNotReadTorrent() throws Exception {
        var connection = open("movie.mp4", null);
        connection.setRequestMethod("HEAD");
        assertEquals(200, connection.getResponseCode());
        assertEquals(SIZE, connection.getContentLength());
        assertTrue(torrent.listeners.isEmpty());
    }

    @Test(timeout = 20000)
    public void disconnectReleasesWaitingReader() throws Exception {
        var uri = URI.create(TorrentStreamServer.makeStreamUrl("127.0.0.1",
                server.getListeningPort(), FakeTorrent.ID, 0, null));
        try (var socket = new Socket("127.0.0.1", server.getListeningPort())) {
            socket.getOutputStream().write(("GET " + uri.getRawPath() + "?" + uri.getRawQuery()
                    + " HTTP/1.1\r\nHost: localhost\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            while (torrent.positions.isEmpty()) {
                Thread.sleep(5);
            }
        }
        /* No piece is finished, so only the disconnect can wake up the reader */
        while (!torrent.positions.isEmpty() || !torrent.listeners.isEmpty()) {
            Thread.sleep(5);
        }
    }

    private HttpURLConnection open(String fileName, String range) throws Exception {
        var url = new URL(TorrentStreamServer.makeStreamUrl("127.0.0.1",
                server.getListeningPort(), FakeTorrent.ID, 0, fileName));
        var connection = (HttpURLConnection) url.openConnection();
        if (range != null) {
            connection.setRequestProperty("Range", range);
        }

        return connection;
    }
}
