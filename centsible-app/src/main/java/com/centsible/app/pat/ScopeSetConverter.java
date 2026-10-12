package com.centsible.app.pat;

import com.centsible.core.auth.Scope;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Set;

/** Stores scopes as a space-separated string, e.g. {@code "txn:read budget:read"}. */
@Converter
public class ScopeSetConverter implements AttributeConverter<Set<Scope>, String> {

    @Override
    public String convertToDatabaseColumn(Set<Scope> scopes) {
        return Scope.format(scopes);
    }

    @Override
    public Set<Scope> convertToEntityAttribute(String column) {
        return Scope.parse(column);
    }
}
