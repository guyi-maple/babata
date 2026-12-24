package cc.guyimaple.project.babata.conversation.service.impl;

import cc.guyimaple.project.babata.common.domain.RunEvent;
import java.util.UUID;

/** 记录已占用的运行标识、轮次序号及可选的重放事件。 */
record TurnReservation(UUID runId, long number, Long messageId, RunEvent replay) {}
