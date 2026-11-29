package com.chirag.gatekeeper.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
public class CatalogController {

    private static final List<Product> PRODUCTS = List.of(
            new Product("notebook", "Notebook"),
            new Product("pencil", "Pencil"));

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("service", "catalog-service", "status", "UP");
    }

    @GetMapping("/products")
    public List<Product> products(@RequestParam(defaultValue = "") String q) {
        String query = q.toLowerCase(Locale.ROOT);
        return PRODUCTS.stream()
                .filter(product -> product.name().toLowerCase(Locale.ROOT).contains(query))
                .toList();
    }

    @GetMapping("/products/{id}")
    public Product product(@PathVariable String id) {
        return PRODUCTS.stream()
                .filter(product -> product.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
    }

    public record Product(String id, String name) {}
}
