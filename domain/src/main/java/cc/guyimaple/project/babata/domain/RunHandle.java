package cc.guyimaple.project.babata.domain;

import java.util.concurrent.Flow;

public interface RunHandle {
    RunIdentificationRef identification();
    Flow.Publisher<RunEvent> events();
}
