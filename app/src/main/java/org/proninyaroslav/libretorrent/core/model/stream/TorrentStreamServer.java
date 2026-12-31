/*
 * Copyright (C) 2018-2025 Yaroslav Pronin <proninyaroslav@mail.ru>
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

import static org.nanohttpd.NanoHTTPD.Response.Status.BAD_REQUEST;
import static org.nanohttpd.NanoHTTPD.Response.Status.FORBIDDEN;
import static org.nanohttpd.NanoHTTPD.Response.Status.NOT_FOUND;
import static org.nanohttpd.NanoHTTPD.Response.Status.NOT_MODIFIED;
import static org.nanohttpd.NanoHTTPD.Response.Status.OK;
import static org.nanohttpd.NanoHTTPD.Response.Status.PARTIAL_CONTENT;
import static org.nanohttpd.NanoHTTPD.Response.Status.RANGE_NOT_SATISFIABLE;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.nanohttpd.NanoHTTPD;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/*
 * The server that allows to stream selected file from a torrent and to which a specific address is assigned.
 * Supports partial content and DLNA (for some file formats)
 */

public class TorrentStreamServer extends NanoHTTPD {
    private static final String TAG = TorrentStreamServer.class.getSimpleName();

    private static final String MIME_OCTET_STREAM = "application/octet-stream";

    private static final HashMap<String, DLNAFileType> DLNA_FILE_TYPES;

    static {
        DLNA_FILE_TYPES = new HashMap<>();
        DLNA_FILE_TYPES.put("mp4", new DLNAFileType("mp4", "video/mp4", "DLNA.ORG_PN=AVC_MP4_BL_L3L_SD_AAC;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000", "Streaming"));
        DLNA_FILE_TYPES.put("avi", new DLNAFileType("avi", "video/x-msvideo", "DLNA.ORG_PN=AVC_MP4_BL_L3L_SD_AAC;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000", "Streaming"));
        DLNA_FILE_TYPES.put("mkv", new DLNAFileType("mkv", "video/x-matroska", "DLNA.ORG_PN=AVC_MKV_MP_HD_AC3;DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000", "Streaming"));
    }

    private static final String STREAM_PATH = "/stream";

    public interface Source {
        @Nullable
        TorrentStream getStream(@NonNull String torrentId, int fileIndex);

        @NonNull
        TorrentInputStream open(@NonNull TorrentStream stream);
    }

    private final Source source;

    public TorrentStreamServer(@NonNull String host, int port, @NonNull Source source) {
        super(host, port);

        this.source = source;
    }

    @Override
    public void start() throws IOException {
        Log.i(TAG, "Start " + TAG);

        super.start();
    }

    @Override
    public void stop() {
        super.stop();

        Log.i(TAG, "Stop " + TAG);
    }

    /*
     * URL format: http://'hostname':'port'/stream/'file_name'?file='file_index'&torrent='torrent_hash'
     * The file name is optional, players use it as a title and to guess the format.
     */

    public static String makeStreamUrl(@NonNull String hostname, int port,
                                       @NonNull String torrentId, int fileIndex,
                                       @Nullable String fileName) {
        try {
            return new URI("http", null, hostname, port,
                    fileName == null ? STREAM_PATH : STREAM_PATH + "/" + fileName,
                    String.format(Locale.ROOT,
                            "file=%d&torrent=%s",
                            fileIndex,
                            torrentId),
                    null)
                    .toASCIIString();
        } catch (URISyntaxException e) {
            return null;
        }
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        String extension = uri.substring(uri.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        DLNAFileType fileType = DLNA_FILE_TYPES.get(extension);

        Response res = handleTorrent(session);
        if (fileType != null && (res.getStatus() == OK || res.getStatus() == PARTIAL_CONTENT))
            fileType.setHeaders(res);

        return res;
    }

    public Response handleTorrent(IHTTPSession httpSession) {
        String uri = httpSession.getUri();
        if (!uri.equals(STREAM_PATH) && !uri.startsWith(STREAM_PATH + "/"))
            return newFixedLengthResponse(BAD_REQUEST, "", "");

        Map<String, String> params = httpSession.getParms();
        if (params.size() < 2)
            return newFixedLengthResponse(BAD_REQUEST, "", "");

        String torrentId = Objects.requireNonNull(params.get("torrent"));

        int fileIndex;
        TorrentStream stream;
        try {
            fileIndex = Integer.parseInt(Objects.requireNonNull(params.get("file")));
            stream = source.getStream(torrentId, fileIndex);
            if (stream == null)
                return newFixedLengthResponse(NOT_FOUND, "", "");

        } catch (Exception e) {
            return newFixedLengthResponse(NOT_FOUND, "", "");
        }

        Map<String, String> header = httpSession.getHeaders();
        try {
            String etag = stream.id;
            long fileSize = stream.fileSize;
            var range = ByteRange.parse(header.get("range"), fileSize);

            String ifNoneMatch = header.get("if-none-match");
            if (ifNoneMatch != null && ("*".equals(ifNoneMatch) || ifNoneMatch.equals(etag))) {
                Response res = newFixedLengthResponse(NOT_MODIFIED, MIME_OCTET_STREAM, "");
                res.addHeader("ETag", etag);

                return res;
            }

            /*
             * Get if-range header. If present, it must match etag or else we
             * should ignore the range request
             */
            String ifRange = header.get("if-range");
            if (range == null || ifRange != null && !etag.equals(ifRange))
                return makeFileResponse(httpSession, stream, OK, new ByteRange(0, fileSize - 1));

            if (!range.isSatisfiable(fileSize)) {
                Response res = newFixedLengthResponse(RANGE_NOT_SATISFIABLE,
                        NanoHTTPD.MIME_PLAINTEXT, "");
                res.addHeader("Content-Range", "bytes */" + fileSize);
                res.addHeader("ETag", etag);

                return res;
            }

            Response res = makeFileResponse(httpSession, stream, PARTIAL_CONTENT, range);
            res.addHeader("Content-Range", range.contentRange(fileSize));

            return res;
        } catch (Throwable e) {
            Log.e(TAG, Log.getStackTraceString(e));

            return newFixedLengthResponse(FORBIDDEN, NanoHTTPD.MIME_PLAINTEXT, "Forbidden");
        }
    }

    private Response makeFileResponse(IHTTPSession httpSession, TorrentStream stream,
                                      Response.Status status, ByteRange range) {
        InputStream is;
        if (httpSession.getMethod() == Method.HEAD) {
            is = new ByteArrayInputStream(new byte[0]);
        } else {
            TorrentInputStream torrentStream = source.open(stream);
            torrentStream.skip(range.start());
            closeOnDisconnect(httpSession.getInputStream(), torrentStream);
            is = torrentStream;
        }

        Response res = newFixedLengthResponse(status, MIME_OCTET_STREAM, is, range.length());
        res.addHeader("Accept-Ranges", "bytes");
        res.addHeader("Content-Length", "" + range.length());
        res.addHeader("ETag", stream.id);
        res.addHeader("Content-Disposition", "inline; filename=" + stream.id);
        /*
         * If the torrent is stopped in the middle of the response, closing
         * the connection is the only way to tell the client about it
         */
        res.addHeader("Connection", "close");

        return res;
    }

    /*
     * On a seek the player drops the connection and opens a new one. The thread of the old
     * connection may wait for a piece at this time and won't notice it until the next write,
     * so its pieces would still compete with the ones the player really needs.
     * The client sends nothing after the request, so the end of its data means a disconnect.
     */
    private void closeOnDisconnect(InputStream client, TorrentInputStream stream) {
        var thread = new Thread(() -> {
            while (true) {
                try {
                    if (client.read() < 0)
                        break;
                } catch (SocketTimeoutException e) {
                    /* Still connected */
                } catch (IOException e) {
                    break;
                }
            }
            stream.close();
        }, TAG + " disconnect watcher");
        thread.setDaemon(true);
        thread.start();
    }

    record DLNAFileType(String extension, String mimeType, String dlnaContentFeatures,
                        String dlnaTransferMode) {

        void setHeaders(Response res) {
            res.addHeader("contentFeatures.dlna.org", this.dlnaContentFeatures);
            res.addHeader("TransferMode.DLNA.ORG", this.dlnaTransferMode);
            res.addHeader("DAAP-Server", "iTunes/11.0.5 (OS X)");
            res.addHeader("Last-Modified", "2015-01-01T10:00:00Z");
            res.setMimeType(this.mimeType);
        }
    }
}
