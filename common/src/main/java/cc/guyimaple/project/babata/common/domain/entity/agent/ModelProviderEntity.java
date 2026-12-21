package cc.guyimaple.project.babata.common.domain.entity.agent;

import cc.guyimaple.project.babata.common.domain.entity.SuperEntity;
import cc.guyimaple.project.babata.common.domain.enums.ModelApiType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@Entity(name = "model_provider")
public class ModelProviderEntity extends SuperEntity {

    private String code;

    private String url;

    private String apiKey;

    private String model;

    @Enumerated(EnumType.STRING)
    private ModelApiType apiType;

}
