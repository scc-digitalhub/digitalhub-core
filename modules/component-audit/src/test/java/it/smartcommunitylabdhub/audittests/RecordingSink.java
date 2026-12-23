/*
 * SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
 *
 * SPDX-License-Identifier: Apache-2.0
 */

package it.smartcommunitylabdhub.audittests;

import it.smartcommunitylabdhub.audit.AuditEntry;
import it.smartcommunitylabdhub.audit.AuditSink;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Keeps entries in memory and the order of the calls
 */
public class RecordingSink implements AuditSink {

    public final LinkedBlockingQueue<AuditEntry> entries = new LinkedBlockingQueue<>();
    public final List<String> calls = new CopyOnWriteArrayList<>();

    public volatile Exception checkFailure;

    @Override
    public void check() throws Exception {
        calls.add("check");
        if (checkFailure != null) {
            throw checkFailure;
        }
    }

    @Override
    public void write(AuditEntry entry) {
        calls.add("write " + entry.record().event().getType());
        entries.add(entry);
    }

    @Override
    public void flush() {
        calls.add("flush");
    }

    public AuditEntry next() throws InterruptedException {
        AuditEntry entry = entries.poll(5, TimeUnit.SECONDS);
        if (entry == null) {
            throw new AssertionError("no audit entry written");
        }
        return entry;
    }
}
