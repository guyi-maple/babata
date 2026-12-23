package cc.guyimaple.project.babata.orchestration.service.impl;

import java.util.Map;

/** 领取事务返回的调用凭证，围栏序号用于拒绝过期回执。 */
record FlowGramClaim(long owner, long run, long fence, Map<String, Object> request, String stop) {}
