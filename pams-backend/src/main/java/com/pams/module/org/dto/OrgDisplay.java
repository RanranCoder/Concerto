package com.pams.module.org.dto;

public record OrgDisplay(long id, String name, String type, String shortName, String logoUrl,
        String themeJson, String enabledPacks, String terminologyJson) {}
