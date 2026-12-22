package cc.guyimaple.project.babata.model;

import cc.guyimaple.project.babata.domain.SecretRef;

record ModelConnection(ModelProfile profile, String baseUrl, SecretRef secret) {}
