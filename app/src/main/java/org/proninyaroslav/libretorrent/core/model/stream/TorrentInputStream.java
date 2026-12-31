/*
 * Copyright (C) 2015-2025 Sébastiaan (github.com/se-bastiaan),
 *                         Yaroslav Pronin <proninyaroslav@mail.ru>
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

import com.sun.jna.Pointer;

import org.proninyaroslav.libretorrent.core.model.TorrentEngineListener;
import org.proninyaroslav.libretorrent.core.model.data.ReadPieceInfo;
import org.proninyaroslav.libretorrent.core.model.session.TorrentDownload;
import org.proninyaroslav.libretorrent.core.model.session.TorrentSession;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.concurrent.TimeUnit;

/*
 * Represent InputStream for a particular file in the torrent.
 * Abstraction implemented on top of the piece reading mechanism,
 * as if you reading a file on the disk.
 *
 * Schematic representation of a possible file:
 *
 *           ...   file0   |           file1           | file2 ...
 *                 _ _ _ _ | _ _ _ _ _ _ _ _ _ _ _ _ _ | _ _
 * pieces:   ...  |_ _ _|_ _ _|_ _ _|_ _ _|_ _ _|_ _ _|_ _ _|  ...
 * (e.g 3 bytes            *         *                 *
 *  per piece)             |         |                 |
 *                     fileStart  filePos             EOF
 */

public class TorrentInputStream extends InputStream {
    public static final int EOF = -1;

    /* Alerts wake up the reader, the timeouts only protect from a missed alert */
    private static final long RECHECK_INTERVAL = 1000; /* ms */
    private static final long READ_RETRY_INTERVAL = 5000; /* ms */
    private static final int NO_PIECE = -1;

    private final TorrentSession session;
    private final TorrentStream stream;
    /* Position from the beginning of the file */
    private long filePos;
    private boolean closed;
    /* The last read piece */
    private int cachedPiece = NO_PIECE;
    private byte[] cache;
    /* The piece requested from libtorrent */
    private int requestedPiece = NO_PIECE;
    private Exception readError;

    public TorrentInputStream(@NonNull TorrentSession session, @NonNull TorrentStream stream) {
        this.session = session;
        this.stream = stream;

        session.addListener(listener);
    }

    @Override
    public synchronized int read() throws IOException {
        var b = new byte[1];

        return read(b, 0, 1) == EOF ? EOF : b[0] & 0xff;
    }

    @Override
    public int read(@NonNull byte[] b) throws IOException {
        return read(b, 0, b.length);
    }

    /*
     * Blocks until the piece at the current position is downloaded.
     * Never reads over the end of this piece, so what is already
     * available is returned without waiting for the next one.
     */

    @Override
    public synchronized int read(@NonNull byte[] b, int off, int len) throws IOException {
        if (off < 0 || len < 0 || len > b.length - off) {
            throw new IndexOutOfBoundsException();
        }
        if (len == 0) {
            return 0;
        }
        checkNotClosed();
        if (filePos >= stream.fileSize) {
            cache = null;
            cachedPiece = NO_PIECE;
            return EOF;
        }

        int piece = stream.pieceAt(filePos);
        if (piece != cachedPiece) {
            loadPiece(piece);
        }

        int pieceOffset = stream.offsetInPiece(filePos);
        int count = (int) Math.min(Math.min(len, cache.length - pieceOffset),
                stream.fileSize - filePos);
        if (count <= 0) {
            throw new IOException("Piece " + piece + " is too short: " + cache.length);
        }
        System.arraycopy(cache, pieceOffset, b, off, count);
        filePos += count;

        return count;
    }

    @Override
    public synchronized long skip(long n) {
        if (n <= 0) {
            return 0;
        }
        long skipped = Math.min(n, stream.fileSize - filePos);
        filePos += skipped;

        return skipped;
    }

    /*
     * Can be called from another thread to interrupt a blocked read
     */

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        cache = null;
        cachedPiece = NO_PIECE;
        session.removeListener(listener);
        var task = session.getTask(stream.torrentId);
        if (task != null) {
            task.releaseStreamReader(this);
        }
        notifyAll();
    }

    private void loadPiece(int piece) throws IOException {
        cache = null;
        cachedPiece = NO_PIECE;
        getTask().setStreamPosition(this, stream, piece);

        while (!getTask().havePiece(piece)) {
            await();
        }

        requestedPiece = piece;
        readError = null;
        try {
            long requestTime = 0;
            while (cachedPiece != piece) {
                if (readError != null) {
                    getTask().resume();
                    throw new IOException("Unable to read piece " + piece, readError);
                }
                long now = System.nanoTime();
                if (requestTime == 0 ||
                        now - requestTime >= TimeUnit.MILLISECONDS.toNanos(READ_RETRY_INTERVAL)) {
                    requestTime = now;
                    getTask().readPiece(piece);
                }
                await();
            }
        } finally {
            requestedPiece = NO_PIECE;
        }
    }

    private void await() throws IOException {
        try {
            wait(RECHECK_INTERVAL);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
        checkNotClosed();
    }

    private void checkNotClosed() throws IOException {
        if (closed) {
            throw new IOException("Stream is closed");
        }
    }

    @NonNull
    private TorrentDownload getTask() throws IOException {
        var task = session.getTask(stream.torrentId);
        if (task == null) {
            throw new IOException("Task " + stream.torrentId + " is null");
        }

        return task;
    }

    private final TorrentEngineListener listener = new TorrentEngineListener() {
        @Override
        public void onReadPiece(@NonNull String id, ReadPieceInfo info) {
            if (stream.torrentId.equals(id)) {
                pieceRead(info);
            }
        }

        @Override
        public void onPieceFinished(@NonNull String id, int piece) {
            if (stream.torrentId.equals(id)) {
                pieceFinished();
            }
        }
    };

    private synchronized void pieceFinished() {
        notifyAll();
    }

    /*
     * The buffer is valid only during this call
     */

    private synchronized void pieceRead(ReadPieceInfo info) {
        if (closed || info.piece != requestedPiece || info.piece == cachedPiece) {
            return;
        }
        if (info.err != null) {
            readError = info.err;
        } else {
            cache = new Pointer(info.bufferPtr).getByteArray(0, info.size);
            cachedPiece = info.piece;
        }
        notifyAll();
    }
}
