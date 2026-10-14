package com.centsible.app.ledger;

import com.centsible.app.security.CurrentUser;
import com.centsible.core.categorization.CategoryCatalogService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The current user's categories, for autocomplete. Only the caller's transactions, splits and rules are read. */
@RestController
@RequestMapping("/api/categories")
public class CategoryController {

    private final CategoryCatalogService catalog;

    public CategoryController(CategoryCatalogService catalog) {
        this.catalog = catalog;
    }

    /** Distinct (case-insensitive) categories, sorted, at most {@link CategoryCatalogService#MAX_CATEGORIES}. */
    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_txn:read')")
    public CategoriesResponse list(Authentication authentication) {
        return new CategoriesResponse(catalog.categories(CurrentUser.id(authentication)));
    }

    public record CategoriesResponse(List<String> categories) {
    }
}
