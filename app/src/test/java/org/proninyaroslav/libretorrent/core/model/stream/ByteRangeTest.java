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
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ByteRangeTest {
    @Test
    public void parsesSingleRange() {
        assertEquals(new ByteRange(0, 99), ByteRange.parse("bytes=0-", 100));
        assertEquals(new ByteRange(10, 19), ByteRange.parse("bytes=10-19", 100));
        assertEquals(new ByteRange(10, 99), ByteRange.parse("bytes=10-5000", 100));
        assertEquals(10, ByteRange.parse("bytes=10-19", 100).length());
        assertEquals("bytes 10-19/100", ByteRange.parse("bytes=10-19", 100).contentRange(100));
    }

    @Test
    public void parsesSuffix() {
        assertEquals(new ByteRange(90, 99), ByteRange.parse("bytes=-10", 100));
        assertEquals(new ByteRange(0, 99), ByteRange.parse("bytes=-500", 100));
        assertFalse(ByteRange.parse("bytes=-0", 100).isSatisfiable(100));
    }

    @Test
    public void startOutsideOfFileIsNotSatisfiable() {
        assertFalse(ByteRange.parse("bytes=100-", 100).isSatisfiable(100));
    }

    @Test
    public void ignoresMalformedHeader() {
        for (var header : new String[]{null, "", "bytes=", "bytes=-", "bytes=a-b", "bytes=5",
                "bytes=20-10", "items=0-1", "bytes=0-1,5-6"}) {
            assertNull(header, ByteRange.parse(header, 100));
        }
    }
}
