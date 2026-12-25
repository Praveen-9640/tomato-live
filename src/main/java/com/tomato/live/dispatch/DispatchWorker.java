package com.tomato.live.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DispatchWorker {
    private static final Logger log = LoggerFactory.getLogger(DispatchWorker.class);
    private final DispatchService dispatch;

    public DispatchWorker(DispatchService dispatch) {
        this.dispatch = dispatch;
    }

    @Scheduled(fixedDelay = 250)
    public void runOnce() {
        for (DispatchService.Job job : dispatch.claim(20)) {
            try {
                dispatch.process(job);
            } catch (RuntimeException e) {
                log.warn("Dispatch job {} failed: {}", job.id(), e.getClass().getSimpleName());
                dispatch.recordFailure(job, e.getClass().getSimpleName());
            }
        }
    }

    @Scheduled(fixedDelay = 1000)
    public void expireOffers() {
        for (DispatchService.Offer offer : dispatch.overdueOffers()) {
            try {
                dispatch.expire(offer);
            } catch (RuntimeException e) {
                log.warn("Expiring offer {} failed: {}", offer.offer_id(), e.getClass().getSimpleName());
            }
        }
    }
}
