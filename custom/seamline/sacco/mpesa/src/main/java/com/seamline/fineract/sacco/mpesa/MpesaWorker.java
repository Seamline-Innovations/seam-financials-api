/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package com.seamline.fineract.sacco.mpesa;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.SmartLifecycle;

/**
 * Background work, every second, as the system user: simulator answers, Sandbox status queries (for missing callbacks),
 * recovery of paid prompts not yet stored, and posting retries (payments left RECEIVED, or FAILED and due again, up to
 * six automatic attempts).
 */
@Slf4j
public class MpesaWorker implements SmartLifecycle {

    private static final int MAX_AUTOMATIC_ATTEMPTS = 6;

    private final SystemContext system;
    private final PaymentPrompts prompts;
    private final PaymentPoster poster;
    private final MpesaStore store;
    private final MpesaProperties properties;
    private final Clock clock;
    private final AtomicLong tick = new AtomicLong();
    private ScheduledExecutorService executor;
    private volatile long lastErrorLog;

    public MpesaWorker(SystemContext system, PaymentPrompts prompts, PaymentPoster poster, MpesaStore store, MpesaProperties properties,
            Clock clock) {
        this.system = system;
        this.prompts = prompts;
        this.poster = poster;
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void start() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "seam-mpesa-worker");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::runOnce, 30, 1, TimeUnit.SECONDS);
    }

    @Override
    public void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null;
    }

    void runOnce() {
        long n = tick.getAndIncrement();
        try {
            system.asSystem(properties.getTenant(), () -> {
                if (properties.getMode() == MpesaMode.SIMULATOR) {
                    prompts.answerSimulated();
                } else if (n % 5 == 0) {
                    prompts.queryWaiting();
                }
                if (n % 10 == 0) {
                    prompts.recoverPaid();
                    OffsetDateTime now = OffsetDateTime.now(clock);
                    for (Long id : store.duePayments(now.minusSeconds(30), now, MAX_AUTOMATIC_ATTEMPTS)) {
                        poster.process(id);
                    }
                }
                return null;
            });
        } catch (RuntimeException e) {
            long now = System.currentTimeMillis();
            if (now - lastErrorLog > 60_000) {
                lastErrorLog = now;
                log.warn("M-Pesa background run failed (logged once a minute): {}", e.toString());
            }
        }
    }
}
