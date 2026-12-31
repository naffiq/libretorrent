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

import com.sun.jna.Memory;
import com.sun.jna.Pointer;

import org.proninyaroslav.libretorrent.core.model.TorrentEngineListener;
import org.proninyaroslav.libretorrent.core.model.data.ReadPieceInfo;
import org.proninyaroslav.libretorrent.core.model.session.TorrentDownload;
import org.proninyaroslav.libretorrent.core.model.session.TorrentSession;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/*
 * A torrent with one streamed file, its pieces are "downloaded" by the test
 */

class FakeTorrent implements AutoCloseable {
    static final String ID = "torrent";

    final byte[] content;
    final TorrentStream stream;
    final Map<Object, Integer> positions = new ConcurrentHashMap<>();
    final Set<Integer> brokenPieces = ConcurrentHashMap.newKeySet();
    final List<TorrentEngineListener> listeners = new CopyOnWriteArrayList<>();
    final TorrentSession session;

    private final int pieceLength;
    private final Set<Integer> have = ConcurrentHashMap.newKeySet();
    private final ExecutorService alerts = Executors.newSingleThreadExecutor();

    FakeTorrent(int pieceLength, int fileOffset, int fileSize, int tail) {
        this.pieceLength = pieceLength;
        content = new byte[fileOffset + fileSize + tail];
        new Random(1).nextBytes(content);
        int first = fileOffset / pieceLength;
        int last = (fileOffset + fileSize - 1) / pieceLength;
        stream = new TorrentStream(ID, 0, first, last, pieceLength, fileOffset, fileSize, pieceSize(last));

        var download = (TorrentDownload) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TorrentDownload.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "havePiece":
                            return have.contains((int) args[0]);
                        case "readPiece":
                            read((int) args[0]);
                            return null;
                        case "setStreamPosition":
                            positions.put(args[0], (int) args[2]);
                            return null;
                        case "releaseStreamReader":
                            positions.remove(args[0]);
                            return null;
                        case "resume":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
        session = (TorrentSession) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{TorrentSession.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getTask":
                            return ID.equals(args[0]) ? download : null;
                        case "addListener":
                            listeners.add((TorrentEngineListener) args[0]);
                            return null;
                        case "removeListener":
                            listeners.remove((TorrentEngineListener) args[0]);
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private int pieceSize(int piece) {
        return Math.min(pieceLength, content.length - piece * pieceLength);
    }

    void finish(int... pieces) {
        for (int piece : pieces) {
            have.add(piece);
            alerts.execute(() -> listeners.forEach((l) -> l.onPieceFinished(ID, piece)));
        }
    }

    void finishAll() {
        for (int p = 0; p * pieceLength < content.length; p++) {
            finish(p);
        }
    }

    private void read(int piece) {
        alerts.execute(() -> {
            ReadPieceInfo info;
            if (brokenPieces.contains(piece)) {
                info = new ReadPieceInfo(piece, 0, 0, new Exception("I/O error"));
            } else {
                int size = pieceSize(piece);
                var memory = new Memory(size);
                memory.write(0, content, piece * pieceLength, size);
                info = new ReadPieceInfo(piece, size, Pointer.nativeValue(memory), null);
                listeners.forEach((l) -> l.onReadPiece(ID, info));
                /* As in libtorrent, the buffer is invalid after the alert */
                memory.clear();
                return;
            }
            listeners.forEach((l) -> l.onReadPiece(ID, info));
        });
    }

    byte[] file(int from, int to) {
        int offset = (int) stream.fileOffset;

        return java.util.Arrays.copyOfRange(content, offset + from, offset + to);
    }

    @Override
    public void close() {
        alerts.shutdownNow();
    }
}
