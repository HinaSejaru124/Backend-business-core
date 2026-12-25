package com.yowyob.businesscore.domain.platform;

import java.util.UUID;

/** Logiciel qu'une organisation a construit avec Business Core et mis en production, montré sur sa fiche publique. */
public record ApplicationPublique(UUID id, String nom, String description, String logoUrl, String couleur,
                                  String siteWebUrl, String supportEmail) {
}
