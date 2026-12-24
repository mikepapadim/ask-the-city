"""Makes src/main/resources/META-INF/resources/zones.json from the city's taxi_zones shapefile: simpler outlines, in kilometres, cut into triangles.

uv run --with pyshp --with shapely tools/zones.py taxi_zones/taxi_zones.shp zones.json
"""
import json
import sys

import shapefile
import shapely
from shapely.geometry import shape

FEET = 0.0003048  # kilometres
reader = shapefile.Reader(sys.argv[1])
records = [r.record.as_dict() for r in reader.shapeRecords()]
shapes = [shapely.make_valid(shape(r.shape.__geo_interface__)) for r in reader.shapeRecords()]
simple = shapely.coverage_simplify(shapes, 260)  # neighbours keep their common border
middle = (985000, 205000)
number = lambda x, y: [round((x - middle[0]) * FEET, 2), round((y - middle[1]) * FEET, 2)]
zones = {}
for record, area in zip(records, simple):
    parts = [p for p in (area.geoms if hasattr(area, "geoms") else [area]) if p.geom_type == "Polygon" and p.area > 200000]
    if not parts:
        parts = [max(area.geoms, key=lambda p: p.area) if hasattr(area, "geoms") else area]
    zone = zones.setdefault(record["LocationID"], {"id": record["LocationID"], "name": record["zone"], "borough": record["borough"].replace("EWR", "New Jersey"), "rings": [], "triangles": []})
    for part in parts:
        for ring in [part.exterior, *part.interiors]:
            zone["rings"].append([v for x, y in ring.coords for v in number(x, y)])
        for triangle in shapely.constrained_delaunay_triangles(part).geoms:
            zone["triangles"] += [v for x, y in list(triangle.exterior.coords)[:3] for v in number(x, y)]
    if "at" not in zone:
        point = max(parts, key=lambda p: p.area).representative_point()
        center = max(parts, key=lambda p: p.area).centroid
        point = center if area.contains(center) else point
        zone["at"] = number(point.x, point.y)
        zone["km2"] = round(area.area * FEET * FEET, 3)
json.dump(sorted(zones.values(), key=lambda z: z["id"]), open(sys.argv[2], "w"), separators=(",", ":"))
print(len(zones), "zones", sum(len(z["triangles"]) // 6 for z in zones.values()), "triangles")
