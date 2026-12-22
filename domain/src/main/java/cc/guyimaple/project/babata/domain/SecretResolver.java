package cc.guyimaple.project.babata.domain;

public interface SecretResolver {
    String resolve(SecretRef reference);
}
