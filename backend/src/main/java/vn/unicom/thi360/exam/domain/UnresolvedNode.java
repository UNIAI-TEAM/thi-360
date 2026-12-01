package vn.unicom.thi360.exam.domain;

import com.fasterxml.jackson.annotation.JsonInclude;

/** A MAPID code a template names but the environment has no node for yet (spec R-6). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UnresolvedNode(String code, String name) {
}
