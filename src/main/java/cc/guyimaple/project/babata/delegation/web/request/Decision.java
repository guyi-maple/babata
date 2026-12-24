package cc.guyimaple.project.babata.delegation.web.request;

/** 用户对特定修订及摘要作出的不可变决定。 */
public record Decision(long revision, String digest, Boolean approved) {}
