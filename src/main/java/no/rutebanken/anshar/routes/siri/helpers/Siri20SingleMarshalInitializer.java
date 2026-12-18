package no.rutebanken.anshar.routes.siri.helpers;

import jakarta.annotation.PostConstruct;
import no.rutebanken.anshar.config.AnsharConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.OutputStream;

/**
 * Builds the SIRI 2.0 model and the writer's state at startup when {@code anshar.siri20.single-marshal.enabled} is
 * on, so that a build whose 2.0 and 2.1 models cannot be matched fails the rollout instead of the first SIRI 2.0
 * response. With the flag off they are not built.
 */
@Component
public class Siri20SingleMarshalInitializer {

    private static final Logger logger = LoggerFactory.getLogger(Siri20SingleMarshalInitializer.class);

    private final boolean enabled;
    private final Runnable build;

    @Autowired
    public Siri20SingleMarshalInitializer(AnsharConfiguration configuration) {
        this(configuration, Siri20SingleMarshalInitializer::buildModel);
    }

    Siri20SingleMarshalInitializer(AnsharConfiguration configuration, Runnable build) {
        this.enabled = configuration.isSiri20SingleMarshalEnabled();
        this.build = build;
    }

    @PostConstruct
    void initialise() {
        if (!enabled) {
            logger.info("anshar.siri20.single-marshal.enabled is false: SIRI 2.0 is written by downgrading to a 2.0 object");
            return;
        }
        long start = System.currentTimeMillis();
        try {
            build.run();
        } catch (RuntimeException | LinkageError e) {
            // A failed static initialiser arrives as ExceptionInInitializerError, or NoClassDefFoundError after that
            throw new IllegalStateException("Cannot build the SIRI 2.0 single-marshal model from the SIRI 2.0 and 2.1 "
                    + "JAXB models; fix the build, or set anshar.siri20.single-marshal.enabled=false to write SIRI 2.0 "
                    + "by downgrading to a 2.0 object", e);
        }
        logger.info("Built the SIRI 2.0 single-marshal model in {} ms", System.currentTimeMillis() - start);
    }

    /** Builds the model and the writer's and filter's static state, by writing an empty {@code Siri} in both modes */
    static void buildModel() {
        Siri20Model.get();
        try {
            for (Siri20XmlWriter.Mode mode : Siri20XmlWriter.Mode.values()) {
                SiriVersionConverter.writeSiri20Xml(new uk.org.siri.siri21.Siri(), OutputStream.nullOutputStream(), mode);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Cannot write an empty Siri as SIRI 2.0", e);
        }
    }
}
