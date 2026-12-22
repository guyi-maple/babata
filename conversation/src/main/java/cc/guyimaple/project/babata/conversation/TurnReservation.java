package cc.guyimaple.project.babata.conversation;

import cc.guyimaple.project.babata.domain.RunEvent;
import java.util.UUID;

record TurnReservation(UUID runId, long number, RunEvent replay) {}
