package io.github.szino.timeledger.config;

import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.core.jackson.TypeNameResolver;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The OpenAPI document (A6a), which the frontend's types are generated from:
 *
 * <ul>
 *   <li>The server is the relative "/" (the frontend calls relative {@code /api} paths), so the
 *       document does not change with the port a test runs on.
 *   <li>A nested record is named with its outer class ({@code Members.View} is {@code
 *       MembersView}): with simple names, two {@code View}s became one schema without an error. Two
 *       classes that still end up with one name stop the document with an error.
 *   <li>A record's fields are required, except those marked {@code @Nullable}, which may also be
 *       {@code null}. The JSpecify annotation sits on the type, where the generator does not look,
 *       so it is read here from the record.
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

  /** Which class each schema name came from, to find the records again. */
  private static final Map<String, Class<?>> NAMES = new ConcurrentHashMap<>();

  @Bean
  OpenAPI openApi() {
    return new OpenAPI()
        .info(new Info().title("Timeledger API").version("1"))
        .servers(List.of(new Server().url("/")))
        .components(
            new Components()
                .addSecuritySchemes(
                    "bearer",
                    new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
        .addSecurityItem(new SecurityRequirement().addList("bearer"));
  }

  @Bean
  ModelResolver modelResolver() {
    // The document is OpenAPI 3.1 (springdoc's default); the resolver must write 3.1 schemas too,
    // otherwise "type" is lost from every object.
    return new ModelResolver(Json.mapper(), new OuterClassNames()).openapi31(true);
  }

  @Bean
  OpenApiCustomizer requiredAndNullable() {
    return api -> {
      if (api.getComponents() == null || api.getComponents().getSchemas() == null) {
        return;
      }
      api.getComponents()
          .getSchemas()
          .forEach((name, schema) -> {
            Class<?> type = NAMES.get(name);
            if (type != null && type.isRecord()) {
              markRecord(type, schema);
            }
          });
    };
  }

  @SuppressWarnings({"rawtypes", "unchecked"})
  private static void markRecord(Class<?> type, Schema schema) {
    Map<String, Schema> properties = schema.getProperties();
    if (properties == null) {
      return;
    }
    List<String> required = new ArrayList<>();
    for (RecordComponent component : type.getRecordComponents()) {
      Schema property = properties.get(component.getName());
      if (property == null) {
        continue;
      }
      if (component.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
        if (property.get$ref() != null) {
          // A reference cannot carry "null" itself: one of the two.
          Schema reference = new Schema().$ref(property.get$ref());
          properties.put(
              component.getName(),
              new Schema().oneOf(List.of(reference, new Schema().type("null"))));
        } else {
          Set<String> types = new TreeSet<>();
          if (property.getTypes() != null) {
            types.addAll(property.getTypes());
          } else if (property.getType() != null) {
            types.add(property.getType());
          }
          types.add("null");
          property.setTypes(types);
        }
      } else {
        required.add(component.getName());
      }
    }
    schema.setRequired(required.isEmpty() ? null : required);
  }

  /** Nested classes are named with their outer class; a name used twice is an error. */
  static final class OuterClassNames extends TypeNameResolver {

    @Override
    protected String getNameOfClass(Class<?> type) {
      String name =
          type.getEnclosingClass() == null
              ? super.getNameOfClass(type)
              : type.getEnclosingClass().getSimpleName() + type.getSimpleName();
      Class<?> before = NAMES.putIfAbsent(name, type);
      if (before != null && !before.equals(type)) {
        throw new IllegalStateException(
            "Two classes have the schema name " + name + ": " + before + " and " + type);
      }
      return name;
    }
  }
}
