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

package org.proninyaroslav.libretorrent.ui.detailtorrent;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.viewpager2.widget.ViewPager2;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.libtorrent4j.SessionManager;
import org.libtorrent4j.SessionParams;
import org.libtorrent4j.SettingsPack;
import org.libtorrent4j.TcpEndpoint;
import org.libtorrent4j.TorrentBuilder;
import org.libtorrent4j.TorrentHandle;
import org.libtorrent4j.TorrentInfo;
import org.libtorrent4j.swig.settings_pack;
import org.proninyaroslav.libretorrent.MainActivity;
import org.proninyaroslav.libretorrent.R;
import org.proninyaroslav.libretorrent.core.RepositoryHelper;
import org.proninyaroslav.libretorrent.core.model.AddTorrentParams;
import org.proninyaroslav.libretorrent.core.model.TorrentEngine;
import org.proninyaroslav.libretorrent.core.model.TorrentInfoProvider;
import org.proninyaroslav.libretorrent.core.model.data.Priority;
import org.proninyaroslav.libretorrent.core.model.session.TorrentSessionImpl;
import org.proninyaroslav.libretorrent.ui.detailtorrent.pages.files.TorrentContentFilesAdapter;
import org.proninyaroslav.libretorrent.ui.home.TorrentListAdapter;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/*
 * Downloads a file from a seed in the same process, the traffic doesn't leave the device.
 *
 * With the argument "media" (path to a video on the device) the installed VLC is started
 * instead of being intercepted and has "playSeconds" to play the video.
 */

@RunWith(AndroidJUnit4.class)
public class WatchFileTest {
    private static final String TAG = "WatchFileTest";
    private static final int PIECE = 256 * 1024;
    private static final int SEED_PORT = 47113;

    @Test
    public void fileIsWatchedWhileDownloading() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var arguments = InstrumentationRegistry.getArguments();
        String media = arguments.getString("media");
        Context context = ApplicationProvider.getApplicationContext();
        File root = new File(context.getCacheDir(), "watch-" + System.nanoTime());
        File source = new File(root, "seed/data");
        File destination = new File(root, "download");
        assertTrue(source.mkdirs());
        assertTrue(destination.mkdirs());
        String movieName = media == null ? "movie #1.mkv" : new File(media).getName();
        File movie = new File(source, movieName);
        makeFile(new File(source, "notes.txt"), 100_000);
        if (media == null) {
            makeFile(movie, 12_345_678);
        } else {
            try (var in = new FileInputStream(media); var out = new FileOutputStream(movie)) {
                in.transferTo(out);
            }
        }
        byte[] encoded = new TorrentBuilder().path(source).pieceSize(PIECE).setPrivate(true)
                .generate().entry().bencode();
        TorrentInfo info = new TorrentInfo(encoded);
        String id = info.infoHash().toHex();
        File torrentFile = new File(root, "fixture.torrent");
        try (var stream = new FileOutputStream(torrentFile)) {
            stream.write(encoded);
        }
        /* Nothing is selected for download, the button has to do it */
        Priority[] priorities = new Priority[info.numFiles()];
        Arrays.fill(priorities, Priority.IGNORE);

        var pref = RepositoryHelper.getSettingsRepository(context);
        boolean dht = pref.enableDht(), lsd = pref.enableLsd(), upnp = pref.enableUpnp(), nat = pref.enableNatPmp();
        pref.enableDht(false);
        pref.enableLsd(false);
        pref.enableUpnp(false);
        pref.enableNatPmp(false);
        var engine = TorrentEngine.getInstance(context);
        var repo = RepositoryHelper.getTorrentRepository(context);
        Field sessionField = TorrentEngine.class.getDeclaredField("session");
        sessionField.setAccessible(true);
        var session = (TorrentSessionImpl) sessionField.get(engine);

        var seed = new SessionManager(false);
        var intentRef = new AtomicReference<Intent>();
        boolean monitorAdded = false;
        var monitor = new Instrumentation.ActivityMonitor() {
            @Override
            public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (!Intent.ACTION_VIEW.equals(intent.getAction())) {
                    return null;
                }
                intentRef.set(intent);

                return media == null
                        ? new Instrumentation.ActivityResult(Activity.RESULT_OK, null)
                        : null;
            }
        };
        try {
            seed.start(new SessionParams(seedSettings()));
            seed.download(info, source.getParentFile());
            await("seed", () -> {
                var handle = seed.find(info.infoHash());
                return handle != null && handle.status(true).isSeeding();
            });
            int rate = media == null ? 1_000_000 : Integer.parseInt(arguments.getString("rate", "1000000"));
            seed.find(info.infoHash()).setUploadLimit(rate);

            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                TorrentInfoProvider.getInstance(context).observeSessionStats()
                        .filter(stats -> stats.listenPort > 0)
                        .firstOrError().timeout(20, TimeUnit.SECONDS).blockingGet();
                var params = new AddTorrentParams(Uri.fromFile(torrentFile).toString(), false,
                        id, info.name(), priorities, Uri.fromFile(destination), false, true, List.of(), false);
                assertNotNull(engine.addTorrentSync(params, false));
                await("torrent handle", () -> session.find(info.infoHash()) != null);
                await("home row", () -> homeRow(scenario, id));
                scenario.onActivity(activity -> assertTrue(homeRowOnMain(activity, id).itemView.performClick()));
                await("details pager", () -> onActivity(scenario, activity -> activity.findViewById(R.id.view_pager) != null));
                scenario.onActivity(activity -> ((ViewPager2) activity.findViewById(R.id.view_pager))
                        .setCurrentItem(DetailPagerAdapter.Page.FILES.position, false));
                await("torrent root", () -> fileRow(scenario, "data"));
                scenario.onActivity(activity -> assertTrue(fileRowOnMain(activity, "data").itemView.performClick()));
                await("files", () -> fileRow(scenario, movieName) && fileRow(scenario, "notes.txt"));

                TorrentHandle handle = session.find(info.infoHash());
                assertTrue("torrent is paused", session.getTask(id).isPaused());
                scenario.onActivity(activity -> {
                    assertEquals(View.VISIBLE, watchButton(activity, movieName).getVisibility());
                    assertEquals(View.GONE, watchButton(activity, "notes.txt").getVisibility());
                });

                instrumentation.addMonitor(monitor);
                monitorAdded = true;
                scenario.onActivity(activity -> assertTrue(watchButton(activity, movieName).performClick()));
                await("player", () -> intentRef.get() != null);
                Intent intent = intentRef.get();
                assertEquals("org.videolan.vlc", intent.getPackage());
                assertEquals("video/*", intent.getType());
                assertEquals(movieName, intent.getStringExtra("title"));
                assertNotNull(intent.getData());
                Log.i(TAG, "url " + intent.getData());

                await("resumed torrent", () -> !session.getTask(id).isPaused());
                int movieIndex = fileIndex(info, movieName);
                await("selected file", () ->
                        handle.filePriorities()[movieIndex].swig() == Priority.DEFAULT.value());
                /* Until then libtorrent drops a seed, because it doesn't need anything from it */
                await("unfinished torrent", () -> !handle.status(true).isFinished());
                seed.find(info.infoHash()).swig().connect_peer(
                        new TcpEndpoint("127.0.0.1", session.getListenPort()).swig());
                await("connected seed", () -> handle.status(true).numPeers() > 0);

                try {
                    Log.i(TAG, "JNA " + com.sun.jna.Native.VERSION + " " + new com.sun.jna.Memory(4).getByteArray(0, 4).length);
                } catch (Throwable e) {
                    Log.e(TAG, "JNA failed", e);
                }
                new Thread(() -> {
                    for (int n = 0; n < 12; n++) {
                        SystemClock.sleep(6000);
                        Log.i(TAG, "DUMP progress " + handle.status(true).progress() + " state " + handle.status(true).state()
                                + " flags " + handle.status(true).flags().to_int() + " peers " + handle.status(true).numPeers()
                                + " queue " + handle.getDownloadQueue().size() + " last piece " + handle.havePiece(info.numPieces() - 2)
                                );
                        for (var t : Thread.getAllStackTraces().entrySet()) {
                            String st = Arrays.toString(t.getValue());
                            if (t.getKey().getName().contains("NanoHttpd Request")) {
                                Log.i(TAG, "DUMP " + t.getKey().getName() + " " + t.getKey().getState() + " " + (st.length() > 900 ? st.substring(0, 900) : st));
                            }
                        }
                    }
                }).start();

                if (media == null) {
                    var url = new URL(intent.getData().toString());
                    long size = movie.length();
                    for (long position : new long[]{size - 100_000, size / 2, 0}) {
                        long start = SystemClock.elapsedRealtime();
                        byte[] actual = download(url, position, 100_000);
                        Log.i(TAG, "position " + position + ": "
                                + (SystemClock.elapsedRealtime() - start) + " ms, progress "
                                + handle.status(true).progress());
                        assertArrayEquals(read(movie, position, 100_000), actual);
                        assertFalse("file is still downloading", handle.status(true).isFinished());
                    }
                } else {
                    long end = SystemClock.elapsedRealtime()
                            + Integer.parseInt(arguments.getString("playSeconds", "40")) * 1000L;
                    while (SystemClock.elapsedRealtime() < end) {
                        Log.i(TAG, "progress " + handle.status(true).progress());
                        SystemClock.sleep(2000);
                    }
                }
            } catch (Throwable e) {
                var handle = session.find(info.infoHash());
                Log.e(TAG, "Test failed, " + (handle == null ? "no torrent"
                        : "progress " + handle.status(true).progress()
                        + ", peers " + handle.status(true).numPeers()
                        + ", state " + handle.status(true).state()
                        + ", priorities " + Arrays.toString(handle.piecePriorities())), e);
                throw e;
            } finally {
                if (monitorAdded) {
                    instrumentation.removeMonitor(monitor);
                }
                engine.deleteTorrents(List.of(id), false);
                await("torrent deletion", () -> repo.getTorrentById(id) == null);
            }
        } finally {
            seed.stop();
            pref.enableDht(dht);
            pref.enableLsd(lsd);
            pref.enableUpnp(upnp);
            pref.enableNatPmp(nat);
            org.apache.commons.io.FileUtils.deleteQuietly(root);
        }
    }

    private static SettingsPack seedSettings() {
        var settings = new SettingsPack().listenInterfaces("127.0.0.1:" + SEED_PORT);
        for (var option : new settings_pack.bool_types[]{
                settings_pack.bool_types.enable_dht, settings_pack.bool_types.enable_lsd,
                settings_pack.bool_types.enable_upnp, settings_pack.bool_types.enable_natpmp,
                settings_pack.bool_types.enable_outgoing_utp,
                settings_pack.bool_types.enable_incoming_utp}) {
            settings.setBoolean(option.swigValue(), false);
        }

        return settings;
    }

    private static byte[] download(URL url, long position, int length) throws Exception {
        var connection = (HttpURLConnection) url.openConnection();
        connection.setReadTimeout(30000);
        connection.setRequestProperty("Range", "bytes=" + position + "-" + (position + length - 1));
        assertEquals(HttpURLConnection.HTTP_PARTIAL, connection.getResponseCode());
        try (var stream = connection.getInputStream()) {
            byte[] data = new byte[length];
            int count = 0;
            int n;
            while (count < length && (n = stream.read(data, count, length - count)) > 0) {
                count += n;
            }
            assertEquals(length, count);

            return data;
        }
    }

    private static byte[] read(File file, long position, int length) throws Exception {
        try (var input = new RandomAccessFile(file, "r")) {
            byte[] data = new byte[length];
            input.seek(position);
            input.readFully(data);

            return data;
        }
    }

    private static void makeFile(File file, int size) throws Exception {
        byte[] bytes = new byte[size];
        new Random(System.nanoTime()).nextBytes(bytes);
        try (var output = new FileOutputStream(file)) {
            output.write(bytes);
        }
    }

    private static int fileIndex(TorrentInfo info, String name) {
        for (int i = 0; i < info.numFiles(); i++) {
            if (info.files().filePath(i).endsWith("/" + name)) return i;
        }
        throw new AssertionError("Missing file " + name);
    }

    private static View watchButton(MainActivity activity, String name) {
        return fileRowOnMain(activity, name).itemView.findViewById(R.id.watch);
    }

    private static boolean homeRow(ActivityScenario<MainActivity> scenario, String id) {
        return onActivity(scenario, activity -> homeRowOnMain(activity, id) != null);
    }

    private static RecyclerView.ViewHolder homeRowOnMain(MainActivity activity, String id) {
        RecyclerView list = activity.findViewById(R.id.torrent_list);
        if (list == null || !(list.getAdapter() instanceof TorrentListAdapter adapter)) return null;
        for (int i = 0; i < adapter.getCurrentList().size(); i++) {
            if (adapter.getCurrentList().get(i).torrentId.equals(id)) return list.findViewHolderForAdapterPosition(i);
        }
        return null;
    }

    private static boolean fileRow(ActivityScenario<MainActivity> scenario, String name) {
        return onActivity(scenario, activity -> fileRowOnMain(activity, name) != null);
    }

    private static RecyclerView.ViewHolder fileRowOnMain(MainActivity activity, String name) {
        RecyclerView list = activity.findViewById(R.id.file_list);
        if (list == null || !(list.getAdapter() instanceof TorrentContentFilesAdapter adapter)) return null;
        for (int i = 0; i < adapter.getCurrentList().size(); i++) {
            if (adapter.getCurrentList().get(i).name.equals(name)) return list.findViewHolderForAdapterPosition(i);
        }
        return null;
    }

    private static boolean onActivity(ActivityScenario<MainActivity> scenario,
                                      java.util.function.Predicate<MainActivity> check) {
        var result = new AtomicBoolean();
        scenario.onActivity(activity -> result.set(check.test(activity)));
        return result.get();
    }

    private static void await(String stage, BooleanSupplier condition) {
        long deadline = SystemClock.elapsedRealtime() + 30000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(30);
        }
        fail("Timed out waiting for " + stage);
    }
}
