package com.vertex.restosphere.service.impl;

import com.vertex.restosphere.dto.request.AreaRequest;
import com.vertex.restosphere.dto.response.AreaResponse;
import com.vertex.restosphere.entity.Area;
import com.vertex.restosphere.exception.ApiException;
import com.vertex.restosphere.repository.AreaRepository;
import com.vertex.restosphere.repository.RestaurantTableRepository;
import com.vertex.restosphere.service.AreaService;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class AreaServiceImpl implements AreaService {

    private final AreaRepository areas;
    private final RestaurantTableRepository tables;
    private final com.vertex.restosphere.service.RestaurantLock restaurantLock;

    public static final int MAX_AREAS = 3;

    @Transactional(readOnly = true)
    @Override
    public List<AreaResponse> list() {
        return areas.findAllByOrderBySortOrderAscNameAsc().stream()
                .map(AreaResponse::from)
                .toList();
    }

    @Override
    public AreaResponse create(AreaRequest req) {
        restaurantLock.acquire();
        String name = req.name().trim();
        if (areas.existsByName(name)) {
            throw ApiException.conflict("Area name already exists");
        }
        List<Area> existing = areas.findAll();
        if (existing.size() >= MAX_AREAS)
            throw ApiException.conflict("Tối đa " + MAX_AREAS + " khu vực.");
        // Each area owns one physical zone (1–3), which sets its table capacity.
        Integer zone =
                java.util.stream.IntStream.rangeClosed(1, 3)
                        .filter(
                                candidate ->
                                        existing.stream()
                                                .noneMatch(
                                                        a ->
                                                                Integer.valueOf(candidate)
                                                                        .equals(a.getFloorZone())))
                        .boxed()
                        .findFirst()
                        .orElseThrow(
                                () -> ApiException.conflict("Tối đa " + MAX_AREAS + " khu vực."));
        Area area = new Area();
        area.setFloorZone(zone);
        area.setName(name);
        applyOptions(area, req);
        return AreaResponse.from(areas.save(area));
    }

    @Override
    public AreaResponse update(UUID id, AreaRequest req) {
        restaurantLock.acquire();
        Area area = find(id);
        String name = req.name().trim();
        if (!name.equals(area.getName()) && areas.existsByName(name)) {
            throw ApiException.conflict("Area name already exists");
        }
        area.setName(name);
        applyOptions(area, req);
        return AreaResponse.from(area);
    }

    @Override
    public void delete(UUID id) {
        restaurantLock.acquire();
        Area area = find(id);
        if (tables.existsByAreaId(id)) {
            throw ApiException.conflict("Area still has tables");
        }
        areas.delete(area);
    }

    private static void applyOptions(Area area, AreaRequest req) {
        if (req.active() != null) area.setActive(req.active());
        if (req.sortOrder() != null) area.setSortOrder(req.sortOrder());
    }

    private Area find(UUID id) {
        return areas.findById(id).orElseThrow(() -> ApiException.notFound("Area"));
    }
}
