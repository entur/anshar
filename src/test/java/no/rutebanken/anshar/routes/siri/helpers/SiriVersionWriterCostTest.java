package no.rutebanken.anshar.routes.siri.helpers;

import no.rutebanken.anshar.routes.RestRouteBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import uk.org.siri.siri21.Siri;

import java.io.OutputStream;
import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The cost of {@link SiriVersionConverter#writeSiri20Xml} against today's path (downgrade to a 2.0 object, then the 2.0
 * marshal), on a large ET delivery, both writing to a stream that discards the bytes.
 */
class SiriVersionWriterCostTest {

    private static final int WARM_UPS = 3;
    private static final int RUNS = 5;

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    private static Siri siri;

    @BeforeAll
    static void build() throws Exception {
        siri = Siri20Reference.largeEtDelivery();
    }

    @FunctionalInterface
    private interface Measure {
        long of(LargestAllocation.Work work) throws Exception;
    }

    private static void reference() throws Exception {
        org.rutebanken.siri20.util.SiriXml.toXml(RestRouteBuilder.downgradeSiriVersion(siri), null, OutputStream.nullOutputStream());
    }

    private static void single() throws Exception {
        SiriVersionConverter.writeSiri20Xml(siri, OutputStream.nullOutputStream(), Siri20XmlWriter.Mode.STREAM);
    }

    /** The lowest of {@link #RUNS} measurements, after {@link #WARM_UPS} unmeasured runs */
    private static long best(LargestAllocation.Work work, Measure measure) throws Exception {
        for (int i = 0; i < WARM_UPS; i++) {
            work.run();
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < RUNS; i++) {
            best = Math.min(best, measure.of(work));
        }
        return best;
    }

    private static long cpu(LargestAllocation.Work work) throws Exception {
        long start = THREADS.getCurrentThreadCpuTime();
        work.run();
        return THREADS.getCurrentThreadCpuTime() - start;
    }

    private static long allocated(LargestAllocation.Work work) throws Exception {
        long thread = Thread.currentThread().threadId();
        long start = THREADS.getThreadAllocatedBytes(thread);
        work.run();
        return THREADS.getThreadAllocatedBytes(thread) - start;
    }

    @Test
    void largeDeliveryTakesLessThan60PercentOfTheReferenceCpu() throws Exception {
        long reference = best(SiriVersionWriterCostTest::reference, SiriVersionWriterCostTest::cpu);
        long single = best(SiriVersionWriterCostTest::single, SiriVersionWriterCostTest::cpu);
        System.out.printf("CPU: single marshal %d ms, reference %d ms, ratio %.2f%n",
                single / 1_000_000, reference / 1_000_000, (double) single / reference);
        assertTrue(single < reference * 0.6,
                "single marshal " + single / 1_000_000 + " ms CPU, reference " + reference / 1_000_000 + " ms");
    }

    @Test
    void largeDeliveryAllocatesLessThanTheReference() throws Exception {
        long reference = best(SiriVersionWriterCostTest::reference, SiriVersionWriterCostTest::allocated);
        long single = best(SiriVersionWriterCostTest::single, SiriVersionWriterCostTest::allocated);
        System.out.printf("Allocated: single marshal %d MB, reference %d MB, ratio %.2f%n",
                single / LargestAllocation.MB, reference / LargestAllocation.MB, (double) single / reference);
        assertTrue(single < reference,
                "single marshal allocated " + single / LargestAllocation.MB + " MB, reference " + reference / LargestAllocation.MB + " MB");
    }

    @Test
    void largestAllocationIsUnder1MB() throws Exception {
        single();   // class loading and the model's one-time setup are not part of a conversion
        long largest = LargestAllocation.of(SiriVersionWriterCostTest::single);
        System.out.printf("Largest allocation: %d KB%n", largest / 1024);
        assertTrue(largest < LargestAllocation.MB, "largest allocation " + largest + " bytes");
    }
}
