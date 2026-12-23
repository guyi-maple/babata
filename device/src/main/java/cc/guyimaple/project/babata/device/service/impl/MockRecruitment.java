package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.device.domain.repository.*;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.task.domain.entity.*;
import cc.guyimaple.project.babata.task.domain.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.*;
import java.util.*;

/** 本地招聘提供方，只使用合成简历与结构化站点数据，不解析网页指令。 */
@Component
@RequiredArgsConstructor
class MockRecruitment {
    private final RecruitmentItemRepository items;
    private final RecruitmentPlanRepository plans;
    private final TaskRunRepository runs;
    private final TaskStepRepository steps;
    private final Clock clock;

    static String target(RecruitmentItemEntity item, RecruitmentPlanEntity p) {
        return "模拟站 / demo / " + item.getThreadId() + " / " + item.getExternalId()
                + " / " + p.getOptions().get("resume") + " / 设备 " + p.getDeviceId();
    }

    static boolean reserve(RecruitmentPlanEntity plan, Clock clock) {
        var date = LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))).toString();
        if (!date.equals(plan.getQuotaDate())) {
            plan.setQuotaDate(date);
            plan.setUsed(0);
        }
        if (plan.getUsed() >= Integer.parseInt(plan.getOptions().get("limit").toString())) return false;
        plan.setUsed(plan.getUsed()+1);
        return true;
    }

    void ingest(DeviceCommandEntity c, Map<String,Object> data, String kind) {
        if (!(data.get("records") instanceof List<?> rows) || rows.size() > 50) throw new IllegalArgumentException();
        var p = plans.findLockedByOwnerIdAndTaskId(c.getOwnerId(), c.getTaskId()).orElseThrow();
        var unique = new LinkedHashMap<String,Map<?,?>>();
        for (Object value : rows) {
            if (!(value instanceof Map<?,?> row)) throw new IllegalArgumentException();
            // 缺少外部标识时仅留作人工复核，禁止依据推测的标识发送。
            String id = row.containsKey("id") ? field(row,"id") : "review-" + UUID.nameUUIDFromBytes(
                    (field(row,"thread") + "\n" + field(row,"body").strip().replaceAll("\\s+", " "))
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (!id.matches("[a-zA-Z0-9_-]{1,60}")) throw new IllegalArgumentException();
            unique.putIfAbsent(id,row);
        }
        if (unique.isEmpty()) return;
        // 站点与账号固定，按外部标识批量消除跨页、重播和重复消息。
        items.findByOwnerIdAndKindAndExternalIdIn(p.getOwnerId(),kind,unique.keySet())
                .forEach(old -> unique.remove(old.getExternalId()));
        var added = new ArrayList<RecruitmentItemEntity>();
        for (var entry : unique.entrySet()) {
            if (!reserve(p,clock)) break;
            var row = entry.getValue();
            var item = new RecruitmentItemEntity();
            item.setOwnerId(p.getOwnerId());
            item.setTaskId(p.getTaskId());
            item.setKind(kind);
            item.setExternalId(entry.getKey());
            item.setThreadId(field(row,"thread"));
            if (!item.getThreadId().matches("[a-zA-Z0-9_-]{1,60}")) throw new IllegalArgumentException();
            item.setBody(field(row,"body"));
            item.setStatus("DRAFT");
            if (!row.containsKey("id")) {
                item.setStatus("REVIEW");
                item.setEvidence("缺少稳定标识，请人工复核");
            } else if ("JOB".equals(kind)) match(item,p);
            else draft(item,p);
            added.add(item);
        }
        items.saveAll(added);
    }

    private String field(Map<?,?> row, String name) {
        if (row.get(name) instanceof String s && !s.isBlank() && s.length() <= 500) return s;
        throw new IllegalArgumentException();
    }

    private void match(RecruitmentItemEntity item, RecruitmentPlanEntity p) {
        var opts = p.getOptions();
        String body = item.getBody();
        String reason = null;
        for (String key : List.of("keyword","region","work")) {
            String term = opts.get(key).toString();
            if (!body.toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT))) reason = "缺少条件 " + term;
        }
        String exclude = opts.get("exclude").toString();
        if (!exclude.isBlank() && body.contains(exclude)) reason = "命中排除项 " + exclude;
        var salary = java.util.regex.Pattern.compile("([0-9]{1,3})K").matcher(body);
        if (!salary.find() || Integer.parseInt(salary.group(1)) < Integer.parseInt(opts.get("salary").toString()))
            reason = "薪资不匹配";
        String skill = "Java-v1".equals(opts.get("resume")) ? "Java" : "Go";
        if (!body.contains(skill)) reason = "简历技能不匹配";
        if (reason != null) {
            item.setStatus("SKIPPED");
            item.setEvidence("0 分 · " + reason);
        } else {
            item.setEvidence("100 分 · " + opts.get("resume") + " 与岗位技能、地区、薪资和工作方式匹配");
            item.setDraft("您好，我有 " + skill + " 开发经验，希望进一步了解该岗位。");
        }
    }

    private void draft(RecruitmentItemEntity item, RecruitmentPlanEntity p) {
        // 合成资料仅确认开发方向，薪资、面试和未提供的个人事实均不自动承诺。
        String skill = "Java-v1".equals(p.getOptions().get("resume")) ? "Java" : "Go";
        boolean known = item.getBody().equals("请介绍开发方向");
        item.setDraft(known ? "您好，我的开发方向是 " + skill + "。" : "您好，这个问题需要我本人确认后再答复。");
        item.setEvidence(known ? "依据合成简历 " + p.getOptions().get("resume") : "敏感或未知事项，请人工补充");
        var run = new TaskRunEntity();
        run.setTaskId(p.getTaskId());
        run.setOwnerId(p.getOwnerId());
        run.setTriggerKey("hr:" + item.getExternalId());
        run.setState(ExecutionState.SUCCEEDED);
        run.setVersionSnapshot(Map.of("kind","device","policy",p.getOptions()));
        run.setPlanVersion(1);
        run.setDeadline(p.getStopAt());
        runs.save(run);
        var step = new TaskStepEntity();
        step.setOwnerId(p.getOwnerId());
        step.setRunId(run.getId());
        step.setLogicalStepId("main");
        step.setExecutorRef("mock.hr.draft@1");
        step.setPlanVersion(1);
        step.setDueAt(clock.instant());
        step.setStatus(ExecutionState.SUCCEEDED);
        step.setInput(Map.of("messageId",item.getExternalId()));
        step.setOutput(Map.of("text",item.getDraft()));
        steps.save(step);
    }
}
