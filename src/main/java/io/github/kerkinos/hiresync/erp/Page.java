package io.github.kerkinos.hiresync.erp;

import java.util.List;

/** One page of a list as the ERP sends it. Machines, hires and accounts all come in pages with these fields. */
public record Page<T>(List<T> items, int page, int pageSize, int totalItems, boolean lastPage) {}
