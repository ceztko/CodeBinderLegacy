/*
 * SPDX-FileCopyrightText: (C) 2026 Francesco Pretto <ceztko@gmail.com>
 * SPDX-License-Identifier: MIT
 */
package CodeBinder;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

// The Java counterpart of .NET GC.AddMemoryPressure()/RemoveMemoryPressure().
// The JVM has no way to tell its collector about memory held outside the Java
// heap: a wrapper of a few bytes that owns megabytes of native memory is
// collected only when the Java heap itself needs it, possibly much later, and
// the native memory grows meanwhile. This class counts the native bytes that
// the wrappers report and, when they grow past a threshold, requests a
// collection itself, as the JDK does for direct buffers in
// java.nio.Bits.reserveMemory(), see
// https://github.com/openjdk/jdk21u/blob/master/src/java.base/share/classes/java/nio/Bits.java
// The wrappers found unreachable are then freed by their finalizers, which also
// remove their pressure.
//
// The threshold defaults to 1/8 of the maximum Java heap. It can be set with
// the "codebinder.memoryPressureThreshold" system property, in bytes with an
// optional k/m/g suffix (-Dcodebinder.memoryPressureThreshold=64m); 0 never
// requests a collection.
final class MemoryPressure
{
    static final String THRESHOLD_PROPERTY = "codebinder.memoryPressureThreshold";

    // Reported by wrappers not yet finalized
    static final AtomicLong _outstanding = new AtomicLong();
    // Reported since the last collection requested here
    static final AtomicLong _sinceCollection = new AtomicLong();
    static final long _threshold = readThreshold();

    private MemoryPressure()
    {
    }

    static void add(long bytes)
    {
        if (bytes <= 0)
            return;

        long outstanding = _outstanding.addAndGet(bytes);
        if (_threshold <= 0)
            return;

        // Both conditions are needed: the outstanding bytes say there is memory
        // to free, the bytes since the last collection keep the collections at
        // most one per threshold reported, also when more than the threshold is
        // legitimately in use. The final reset lets only one thread collect
        if (_sinceCollection.addAndGet(bytes) >= _threshold
            && outstanding >= _threshold
            && _sinceCollection.getAndSet(0) >= _threshold)
        {
            // Not System.gc(): on Android it's only a hint
            Runtime.getRuntime().gc();
        }
    }

    static void remove(long bytes)
    {
        if (bytes <= 0)
            return;

        _outstanding.addAndGet(-bytes);
    }

    static long readThreshold()
    {
        String value = null;
        try
        {
            value = System.getProperty(THRESHOLD_PROPERTY);
        }
        catch (SecurityException e)
        {
            // Use the default
        }

        if (value != null)
        {
            Long parsed = parseSize(value);
            if (parsed != null)
                return parsed;
        }

        long maxHeap = Runtime.getRuntime().maxMemory();
        if (maxHeap == Long.MAX_VALUE)
            return 256L * 1024 * 1024;

        return maxHeap / 8;
    }

    // "1048576", "1024k", "64m", "1g"; null if not valid
    static Long parseSize(String value)
    {
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty())
            return null;

        long multiplier = 1;
        char suffix = text.charAt(text.length() - 1);
        switch (suffix)
        {
            case 'k':
                multiplier = 1024L;
                break;
            case 'm':
                multiplier = 1024L * 1024;
                break;
            case 'g':
                multiplier = 1024L * 1024 * 1024;
                break;
        }

        if (multiplier != 1)
            text = text.substring(0, text.length() - 1).trim();

        try
        {
            long size = Long.parseLong(text);
            if (size < 0)
                return null;

            return size * multiplier;
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }
}
