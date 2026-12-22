package cc.guyimaple.project.babata.model;

import java.util.UUID;

public record Provider(UUID id, String name, String baseUrl, boolean enabled) {}
