package com.vesco.sleeptracker;

import java.time.*;
import java.util.*;

final class Samples {
    static void toggle(Archive a) {
        if (!BuildConfig.DEBUG)
            return;
        List<Night> nights = a.history();
        boolean clear = nights.stream().anyMatch(n -> n.sample);
        a.db().beginTransaction();
        try {
            if (clear) {
                for (Night n : nights)
                    if (n.sample)
                        a.delete(n.id);
            } else {
                for (int day = 1; day <= 60; day++) {
                    if (day % 9 == 0)
                        continue;
                    Night n = new Night();
                    n.id = UUID.randomUUID().toString();
                    n.enabled = 7;
                    n.rate = 16000;
                    n.sample = n.finished = true;
                    n.start = LocalDate.now()
                                  .minusDays(day)
                                  .atTime(22 + day % 2, day * 13 % 60)
                                  .atZone(ZoneId.systemDefault())
                                  .toInstant()
                                  .toEpochMilli();
                    n.end = n.start + (330 + day * 47 % 210) * 60000L;
                    if (n.end > System.currentTimeMillis())
                        continue;
                    n.rating = day % 4 == 0 ? 0 : 1 + day % 5;
                    n.tags = day % 3 == 0 ? 9 : 4;
                    a.insertNight(n);
                    int count = (day * 11) % 19;
                    for (int j = 0; j < count; j++) {
                        Night.Segment s = new Night.Segment();
                        s.id = UUID.randomUUID().toString();
                        s.start =
                            n.start + (n.end - n.start) * (j / 3 + 1) / (count / 3 + 2) + (j % 3) * 8000L;
                        s.length = 8000;
                        s.power = .001;
                        s.peak = .12;
                        s.labels = 1 << ((day + j / 3) % 3);
                        a.segment(n, s);
                    }
                    for (long at = n.start; at + 8000 < n.end; at += 600000) {
                        Night.Segment s = new Night.Segment();
                        s.id = UUID.randomUUID().toString();
                        s.start = at;
                        s.length = 8000;
                        s.power = .00001 * (2 + Math.sin((at - n.start) / 600000.0));
                        s.peak = 3 * Math.sqrt(s.power);
                        a.segment(n, s);
                    }
                }
            }
            a.db().setTransactionSuccessful();
        } finally {
            a.db().endTransaction();
        }
    }
}
