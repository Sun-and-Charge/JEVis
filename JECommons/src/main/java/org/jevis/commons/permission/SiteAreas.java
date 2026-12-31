/**
 * Copyright (C) 2026 Sun and Charge Germany GmbH
 * <p>
 * This file is part of JECommons.
 * <p>
 * JECommons is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation in version 3.
 * <p>
 * JECommons is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 * <p>
 * You should have received a copy of the GNU General Public License along with
 * JECommons. If not, see <http://www.gnu.org/licenses/>.
 * <p>
 * JECommons is part of the JEVis project, see <https://github.com/Sun-and-Charge/JEVis>.
 */
package org.jevis.commons.permission;

import java.util.*;

import static org.jevis.api.JEVisConstants.ObjectRelationship.*;

/**
 * Finer site roles: rights per site and {@link Area} (user decisions 2026-12-16/17, docs/WEB-API.md "Finer site
 * roles: areas per site").
 * <p>
 * Every area of a site has one group "&lt;site&gt; – &lt;Bereich&gt;" in the group directory of the site; the group owns the
 * area directories of the site (the topmost directory of an area class below the site, not crossing into another
 * building or organisation) and, with {@code includeSubtree}, their contents. The level of a user in an area is his
 * membership in the area group ({@link Level}). A group "&lt;site&gt; – Zugang" with READ owns the site and the objects on
 * the way to the area directories and has the entry point; every user with an area level is a READ member of it.
 * <p>
 * "Verwalten" ({@code manage}) is the "– Verwalten" group of {@link SiteSharing}: it owns the administration of the site,
 * the area groups and the access group, so that site managers set the levels; it no longer implies content rights.
 * Users that get area levels leave the old "– Ansehen" / "– Bearbeiten" groups ({@link RightsPlan.Category#LEGACY}).
 * <p>
 * {@link Area#ANALYSIS} and {@link Area#FINANCE} at {@link Level#VIEW} or higher imply {@link Level#VIEW} in
 * {@link Area#DATA} (a READ membership, {@link RightsPlan.Category#AREA_IMPLIED}).
 * <p>
 * The result is a {@link RightsPlan}; nothing is changed here. Running a plan twice plans nothing the second time.
 */
public class SiteAreas {

    static final String[] ACCESS = {"Zugang", "Access"};
    private final RightsModel model;
    private final RightsModel.Node location;
    private final String name;
    private final SiteSharing sharing;
    private final Map<Area, RightsModel.Node> groups = new EnumMap<>(Area.class);
    private final Map<Area, List<RightsModel.Node>> directories = new EnumMap<>(Area.class);
    private final List<RightsModel.Node> pathNodes = new ArrayList<>();
    private RightsModel.Node access;

    /**
     * @param model        snapshot of the server
     * @param locationId   the organisation or building
     * @param locationName name used for new groups; null uses the object name
     */
    public SiteAreas(RightsModel model, long locationId, String locationName) {
        this.model = model;
        this.sharing = new SiteSharing(model, locationId, locationName);
        this.location = sharing.getLocation();
        this.name = sharing.getLocationName();
        resolveGroups();
        resolveDirectories();
    }

    public static String groupName(String locationName, Area area) {
        return locationName + SiteSharing.SEPARATOR + area.german;
    }

    static Map<String, String> localNames(String locationName, String german, String english) {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("en", locationName + SiteSharing.SEPARATOR + english);
        names.put("de", locationName + SiteSharing.SEPARATOR + german);
        return names;
    }

    /**
     * Server rule "settings" (2026-12-17): writing this attribute of an object of this class needs
     * {@link Area#CONFIG} ≥ {@link Level#EDIT} when the object belongs to {@link Area#DATA}.
     */
    public static boolean isSettingsAttribute(String className, String attributeName) {
        return SETTINGS_CLASSES.contains(className) && !"Value".equals(attributeName);
    }

    static final Set<String> SETTINGS_CLASSES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "Data", "String Data", "Base Data", "Clean Data")));

    /**
     * Class of the notes below data rows; notes belong to {@link Area#OPERATIONS}.
     */
    public static final String CLASS_NOTES = "Data Notes";

    /**
     * Directory class of {@link Area#OPERATION} (tender point 14) and the names of the directory the area setup creates.
     */
    public static final String CLASS_CONTROL_POINT_DIRECTORY = "Control Point Directory";
    static final String[] CONTROL_POINTS = {"Steuerungen", "Control Points"};

    /**
     * For per-request rules that do not build a snapshot: the area whose group name ("&lt;site&gt; – Daten", also with
     * the English word or another separator) this is.
     *
     * @return the area, or null if the name does not end with an area word
     */
    public static Area areaOfGroupName(String groupName) {
        for (Area area : Area.values()) {
            if (endsWithWord(groupName, area.german, area.english)) return area;
        }
        return null;
    }

    /**
     * @return whether the name is that of an access group ("&lt;site&gt; – Zugang" / "– Access")
     */
    public static boolean isAccessGroupName(String groupName) {
        return endsWithWord(groupName, ACCESS[0], ACCESS[1]);
    }

    /**
     * @return whether the name is that of a manage group ("&lt;site&gt; – Verwalten" / "– Manage", {@link SiteSharing.Preset#MANAGE})
     */
    public static boolean isManageGroupName(String groupName) {
        return endsWithWord(groupName, SiteSharing.Preset.MANAGE.german, SiteSharing.Preset.MANAGE.english);
    }

    private static boolean endsWithWord(String name, String german, String english) {
        if (name == null) return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);
        for (String separator : SiteSharing.SEPARATORS) {
            if (lower.endsWith((separator + german).toLowerCase(Locale.ROOT))
                    || lower.endsWith((separator + english).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    public RightsModel.Node getLocation() {
        return location;
    }

    public String getLocationName() {
        return name;
    }

    /**
     * @return the area group, or null if it does not exist yet
     */
    public RightsModel.Node getGroup(Area area) {
        return groups.get(area);
    }

    /**
     * @return the access group "– Zugang", or null
     */
    public RightsModel.Node getAccessGroup() {
        return access;
    }

    /**
     * @return the "– Verwalten" group, or null
     */
    public RightsModel.Node getManageGroup() {
        return sharing.getGroup(SiteSharing.Preset.MANAGE);
    }

    /**
     * @return the area directories of the site (topmost directories of the area classes), in tree order
     */
    public List<RightsModel.Node> getDirectories(Area area) {
        return Collections.unmodifiableList(directories.getOrDefault(area, Collections.emptyList()));
    }

    /**
     * @return true if the site already uses areas (an area or access group exists)
     */
    public boolean usesAreas() {
        return access != null || !groups.isEmpty();
    }

    /**
     * @return the area if the object is one of the area directories of this site (only Sys Admins delete them)
     */
    public Area areaOfDirectory(long objectId) {
        for (Map.Entry<Area, List<RightsModel.Node>> entry : directories.entrySet()) {
            for (RightsModel.Node node : entry.getValue()) if (node.id == objectId) return entry.getKey();
        }
        return null;
    }

    /* ------------------------------------------------------------------ resolve */

    private void resolveGroups() {
        List<RightsModel.Node> candidates = new ArrayList<>();
        for (RightsModel.Node node : model.getDescendants(location.id)) {
            if (RightsModel.CLASS_GROUP.equals(node.className) && !node.isDeleted()) candidates.add(node);
        }
        for (Area area : Area.values()) {
            RightsModel.Node found = find(candidates, area.german, area.english);
            if (found != null) groups.put(area, found);
        }
        access = find(candidates, ACCESS[0], ACCESS[1]);
    }

    private RightsModel.Node find(List<RightsModel.Node> candidates, String german, String english) {
        List<String> names = new ArrayList<>();
        for (String separator : SiteSharing.SEPARATORS) {
            names.add(name + separator + german);
            names.add(name + separator + english);
            if (!name.equals(location.name)) {
                names.add(location.name + separator + german);
                names.add(location.name + separator + english);
            }
        }
        for (RightsModel.Node group : candidates) {
            if (group.matchesName(names)) return group;
        }
        /* renamed site: a group that owns the site and ends with the area word */
        for (RightsModel.Node group : candidates) {
            if (!model.has(location.id, group.id, OWNER)) continue;
            List<String> own = new ArrayList<>(group.localNames.values());
            own.add(group.name);
            for (String candidate : own) {
                if (candidate == null) continue;
                String lower = candidate.trim().toLowerCase(Locale.ROOT);
                for (String separator : SiteSharing.SEPARATORS) {
                    if (lower.endsWith((separator + german).toLowerCase(Locale.ROOT))
                            || lower.endsWith((separator + english).toLowerCase(Locale.ROOT))) {
                        return group;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Walks the site: stops at area directories, at the administration and at other buildings/organisations; the
     * objects passed on the way to an area directory are path nodes.
     */
    private void resolveDirectories() {
        walk(location.id, new ArrayList<>(), new HashSet<>(Collections.singleton(location.id)));
    }

    private void walk(long parent, List<RightsModel.Node> way, Set<Long> seen) {
        for (RightsModel.Node kid : model.getChildren(parent)) {
            if (kid.isDeleted() || !seen.add(kid.id)) continue;
            if (RightsModel.CLASS_ADMINISTRATION_DIRECTORY.equals(kid.className)
                    || RightsModel.CLASS_BUILDING.equals(kid.className)
                    || RightsModel.CLASS_ORGANIZATION.equals(kid.className)) continue;
            Area area = Area.ofDirectoryClass(kid.className);
            if (area != null) {
                directories.computeIfAbsent(area, a -> new ArrayList<>()).add(kid);
                for (RightsModel.Node node : way) if (!pathNodes.contains(node)) pathNodes.add(node);
                continue;
            }
            way.add(kid);
            walk(kid.id, way, seen);
            way.remove(way.size() - 1);
        }
    }

    /**
     * @return the objects between the site and its area directories (owned by the access group)
     */
    public List<RightsModel.Node> getPathNodes() {
        return Collections.unmodifiableList(pathNodes);
    }

    /* ------------------------------------------------------------------ read back */

    /**
     * The users with an area level or "Verwalten" on this site.
     *
     * @return user id → levels, sorted by user name
     */
    public Map<Long, UserAreas> current() {
        Map<Long, UserAreas> found = new HashMap<>();
        for (Map.Entry<Area, RightsModel.Node> entry : groups.entrySet()) {
            for (Map.Entry<Long, Integer> member : members(entry.getValue()).entrySet()) {
                Level level = Level.ofMask(entry.getKey(), member.getValue());
                if (level == Level.NONE) continue;
                found.computeIfAbsent(member.getKey(), id -> new UserAreas()).levels.put(entry.getKey(), level);
            }
        }
        RightsModel.Node manage = getManageGroup();
        if (manage != null) {
            for (Map.Entry<Long, Integer> member : members(manage).entrySet()) {
                if ((member.getValue() & Rights.READ) != 0) found.computeIfAbsent(member.getKey(), id -> new UserAreas()).manage = true;
            }
        }
        for (UserAreas user : found.values()) {
            user.manage = Boolean.TRUE.equals(user.manage);
            user.splitImplied();
        }
        List<Long> ids = new ArrayList<>(found.keySet());
        ids.sort(Comparator.comparing((Long id) -> model.get(id).name.toLowerCase(Locale.ROOT)).thenComparing(id -> id));
        Map<Long, UserAreas> result = new LinkedHashMap<>();
        for (Long id : ids) result.put(id, found.get(id));
        return result;
    }

    private Map<Long, Integer> members(RightsModel.Node group) {
        Map<Long, Integer> result = new HashMap<>();
        for (RightsModel.Rel rel : model.getRelationshipsTo(group.id)) {
            if (!Rights.isMemberType(rel.type) || rel.from == group.id) continue;
            RightsModel.Node user = model.get(rel.from);
            if (user == null || user.isDeleted() || !RightsModel.CLASS_USER.equals(user.className)) continue;
            result.merge(user.id, Rights.bitOfMemberType(rel.type), (a, b) -> a | b);
        }
        return result;
    }

    /* ------------------------------------------------------------------ plan */

    /**
     * @param assignments    user id → wanted state; areas missing in {@link UserAreas#levels} stay unchanged, a null
     *                       {@link UserAreas#manage} keeps "Verwalten" as it is. Users not in the map are not changed.
     * @param includeSubtree the area groups also own the existing contents of their directories
     */
    public RightsPlan plan(Map<Long, UserAreas> assignments, boolean includeSubtree) {
        RightsPlan plan = new RightsPlan();
        Map<Long, RightsPlan.Ref> refs = new HashMap<>();
        RightsPlan.Ref locationRef = ref(plan, refs, location);
        Map<Long, UserAreas> current = current();

        /* the wanted levels per user: current levels for missing areas, implied DATA view recomputed */
        Map<Long, UserAreas> wanted = new LinkedHashMap<>();
        for (Map.Entry<Long, UserAreas> entry : assignments.entrySet()) {
            UserAreas now = current.getOrDefault(entry.getKey(), new UserAreas());
            UserAreas want = new UserAreas();
            for (Area area : Area.values()) {
                Level level = entry.getValue().levels.containsKey(area) ? entry.getValue().levels.get(area) : now.levels.get(area);
                if (level != null && !level.validFor(area)) {
                    plan.addWarning("level " + level + " is not valid in area " + area + " (user " + entry.getKey() + ")");
                    level = now.levels.get(area);
                }
                if (level != null && level != Level.NONE) want.levels.put(area, level);
            }
            want.manage = entry.getValue().manage != null ? entry.getValue().manage : now.manage;
            want.computeImplied();
            wanted.put(entry.getKey(), want);
        }

        Set<Area> needed = EnumSet.noneOf(Area.class);
        needed.addAll(groups.keySet());
        boolean anyArea = !groups.isEmpty();
        for (UserAreas want : wanted.values()) {
            for (Area area : Area.values()) {
                if (want.effective(area) != Level.NONE) {
                    needed.add(area);
                    anyArea = true;
                }
            }
        }
        boolean needManage = getManageGroup() != null;
        for (UserAreas want : wanted.values()) needManage |= Boolean.TRUE.equals(want.manage);
        if (needed.isEmpty() && access == null && !needManage) return plan;

        /* groups */
        BuildingRightsTemplate.Structure structure = new BuildingRightsTemplate(model, location.id, name)
                .resolve(new BuildingRightsTemplate.Options());
        GroupDirectory dir = new GroupDirectory(plan, refs, locationRef, structure);
        Map<Area, RightsPlan.Ref> areaRefs = new EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            if (!needed.contains(area)) continue;
            RightsModel.Node existing = groups.get(area);
            areaRefs.put(area, existing != null ? ref(plan, refs, existing)
                    : plan.create(dir.groupDir(), groupName(name, area), RightsModel.CLASS_GROUP,
                    localNames(name, area.german, area.english), RightsPlan.Category.AREA_GROUP));
        }
        RightsPlan.Ref accessRef = null;
        if (access != null) accessRef = ref(plan, refs, access);
        else if (anyArea) accessRef = plan.create(dir.groupDir(), name + SiteSharing.SEPARATOR + ACCESS[0], RightsModel.CLASS_GROUP,
                localNames(name, ACCESS[0], ACCESS[1]), RightsPlan.Category.AREA_GROUP);
        RightsModel.Node manageNode = getManageGroup();
        RightsPlan.Ref manageRef = null;
        if (manageNode != null) manageRef = ref(plan, refs, manageNode);
        else if (needManage) manageRef = plan.create(dir.groupDir(), SiteSharing.groupName(name, SiteSharing.Preset.MANAGE), RightsModel.CLASS_GROUP,
                SiteSharing.groupLocalNames(name, SiteSharing.Preset.MANAGE), RightsPlan.Category.GROUP);

        /* tender point 14: the site gets its directory "Steuerungen" with the first "Bedienung" group */
        Map<Area, List<RightsPlan.Ref>> createdDirectories = new EnumMap<>(Area.class);
        if (areaRefs.containsKey(Area.OPERATION) && directories.getOrDefault(Area.OPERATION, Collections.emptyList()).isEmpty()) {
            Map<String, String> dirNames = new LinkedHashMap<>();
            dirNames.put("en", CONTROL_POINTS[1]);
            dirNames.put("de", CONTROL_POINTS[0]);
            createdDirectories.computeIfAbsent(Area.OPERATION, a -> new ArrayList<>()).add(
                    plan.create(locationRef, CONTROL_POINTS[0], CLASS_CONTROL_POINT_DIRECTORY, dirNames, RightsPlan.Category.DIRECTORY));
        }

        /* ownership: access owns the site and the way, area groups own their directories (and contents) */
        if (accessRef != null) {
            ensureRel(plan, locationRef, accessRef, OWNER, RightsPlan.Category.ACCESS);
            ensureRel(plan, accessRef, locationRef, ROOT, RightsPlan.Category.ENTRY_POINT);
            for (RightsModel.Node node : pathNodes) ensureRel(plan, ref(plan, refs, node), accessRef, OWNER, RightsPlan.Category.ACCESS);
        }
        for (Map.Entry<Area, RightsPlan.Ref> entry : areaRefs.entrySet()) {
            for (RightsPlan.Ref created : createdDirectories.getOrDefault(entry.getKey(), Collections.emptyList())) {
                ensureRel(plan, created, entry.getValue(), OWNER, RightsPlan.Category.AREA_OWNER);
            }
            for (RightsModel.Node directory : directories.getOrDefault(entry.getKey(), Collections.emptyList())) {
                ensureRel(plan, ref(plan, refs, directory), entry.getValue(), OWNER, RightsPlan.Category.AREA_OWNER);
                if (!includeSubtree) continue;
                for (RightsModel.Node node : model.getDescendants(directory.id)) {
                    if (node.isDeleted() || RightsModel.CLASS_ADMINISTRATION_DIRECTORY.equals(node.className)) continue;
                    ensureRel(plan, ref(plan, refs, node), entry.getValue(), OWNER, RightsPlan.Category.AREA_OWNER);
                    /* notes belong to "Betrieb" (2026-12-17), also those below data rows */
                    RightsPlan.Ref operations = areaRefs.get(Area.OPERATIONS);
                    if (CLASS_NOTES.equals(node.className) && operations != null && entry.getKey() != Area.OPERATIONS) {
                        ensureRel(plan, ref(plan, refs, node), operations, OWNER, RightsPlan.Category.AREA_OWNER);
                    }
                }
            }
        }
        /* "Verwalten" administers the site and owns the area and access groups, so that managers set the levels */
        if (manageRef != null) {
            ensureRel(plan, locationRef, manageRef, OWNER, RightsPlan.Category.OWNER);
            ensureRel(plan, manageRef, locationRef, ROOT, RightsPlan.Category.ENTRY_POINT);
            dir.ownAdministration(manageRef);
            ensureRel(plan, manageRef, manageRef, OWNER, RightsPlan.Category.OWNER);
            for (RightsPlan.Ref group : areaRefs.values()) ensureRel(plan, group, manageRef, OWNER, RightsPlan.Category.OWNER);
            if (accessRef != null) ensureRel(plan, accessRef, manageRef, OWNER, RightsPlan.Category.OWNER);
        }

        /* memberships */
        for (Map.Entry<Long, UserAreas> entry : wanted.entrySet()) {
            RightsModel.Node user = model.get(entry.getKey());
            if (user == null || user.isDeleted() || !RightsModel.CLASS_USER.equals(user.className)) {
                plan.addWarning("unknown user: " + entry.getKey());
                continue;
            }
            UserAreas want = entry.getValue();
            UserAreas before = current.getOrDefault(user.id, new UserAreas());
            RightsPlan.Ref userRef = ref(plan, refs, user);
            Map<Long, Integer> memberships = Rights.membershipsOf(model, user.id);
            Map<Long, Integer> roleGrants = roleGrants(user.id);
            boolean anyLevel = false;
            for (Map.Entry<Area, RightsPlan.Ref> areaEntry : areaRefs.entrySet()) {
                Level explicit = want.levels.getOrDefault(areaEntry.getKey(), Level.NONE);
                Level implied = want.implied.contains(areaEntry.getKey()) ? Level.VIEW : Level.NONE;
                anyLevel |= explicit != Level.NONE || implied != Level.NONE;
                /* implied now, or implied before (its removal is shown as implied too) */
                int impliedBits = (implied.mask | (before.implied.contains(areaEntry.getKey()) ? Level.VIEW.mask : 0)) & ~explicit.mask;
                setMembership(plan, userRef, areaEntry.getValue(), memberships, roleGrants, explicit.mask | (implied.mask & ~explicit.mask),
                        bit -> (bit & impliedBits) != 0 ? RightsPlan.Category.AREA_IMPLIED : RightsPlan.Category.AREA_MEMBERSHIP);
            }
            if (accessRef != null) {
                setMembership(plan, userRef, accessRef, memberships, roleGrants, anyLevel ? Rights.READ : 0, bit -> RightsPlan.Category.ACCESS);
            }
            if (manageRef != null) {
                setMembership(plan, userRef, manageRef, memberships, roleGrants, Boolean.TRUE.equals(want.manage) ? Rights.ALL : 0,
                        bit -> RightsPlan.Category.MEMBERSHIP);
            }
            /* the old preset groups are replaced by the areas */
            for (SiteSharing.Preset preset : Arrays.asList(SiteSharing.Preset.VIEW, SiteSharing.Preset.EDIT)) {
                RightsModel.Node old = sharing.getGroup(preset);
                if (old == null) continue;
                RightsPlan.Ref oldRef = ref(plan, refs, old);
                setMembership(plan, userRef, oldRef, memberships, roleGrants, 0, bit -> RightsPlan.Category.LEGACY);
            }
        }
        return plan;
    }

    /**
     * Conversion of the old presets: "– Ansehen" → all areas {@link Level#VIEW}, "– Bearbeiten" → {@link Level#EDIT},
     * "– Verwalten" → manage + all areas {@link Level#EDIT}. The new memberships come before the removal of the old ones.
     */
    public RightsPlan convert(boolean includeSubtree) {
        Map<Long, UserAreas> assignments = new LinkedHashMap<>();
        for (Map.Entry<Long, SiteSharing.Preset> entry : sharing.currentPresets().entrySet()) {
            assignments.put(entry.getKey(), UserAreas.ofPreset(entry.getValue()));
        }
        return plan(assignments, includeSubtree);
    }

    /**
     * @return the area levels of an old preset (the shorthand of the sharing API)
     */
    public static UserAreas presetLevels(SiteSharing.Preset preset) {
        return UserAreas.ofPreset(preset);
    }

    private interface CategoryOfBit {
        RightsPlan.Category of(int bit);
    }

    private void setMembership(RightsPlan plan, RightsPlan.Ref user, RightsPlan.Ref group, Map<Long, Integer> memberships,
                               Map<Long, Integer> roleGrants, int mask, CategoryOfBit category) {
        Long groupId = group.isPlanned() ? null : group.getId();
        int has = groupId == null ? 0 : memberships.getOrDefault(groupId, 0);
        int desired = mask | (groupId == null ? 0 : roleGrants.getOrDefault(groupId, 0));
        for (Integer type : Rights.memberTypes(desired & ~has)) {
            plan.addRelationship(user, group, type, category.of(Rights.bitOfMemberType(type)));
        }
        for (Integer type : Rights.memberTypes(has & ~desired)) {
            plan.removeRelationship(user, group, type, category.of(Rights.bitOfMemberType(type)));
        }
    }

    private Map<Long, Integer> roleGrants(long userId) {
        Map<Long, Integer> result = new HashMap<>();
        for (Long roleId : Rights.rolesOf(model, userId)) {
            RightsModel.Node role = model.get(roleId);
            if (role == null || role.isDeleted()) continue;
            Rights.roleRightsOf(model, roleId).forEach((group, mask) -> result.merge(group, mask, (a, b) -> a | b));
        }
        return result;
    }

    private static RightsPlan.Ref ref(RightsPlan plan, Map<Long, RightsPlan.Ref> refs, RightsModel.Node node) {
        return refs.computeIfAbsent(node.id, id -> plan.existing(node));
    }

    private void ensureRel(RightsPlan plan, RightsPlan.Ref from, RightsPlan.Ref to, int type, RightsPlan.Category category) {
        if (!from.isPlanned() && !to.isPlanned() && model.has(from.getId(), to.getId(), type)) return;
        plan.addRelationship(from, to, type, category);
    }

    /**
     * The administration and group directory of the site, created on first use (as {@link SiteSharing}).
     */
    private class GroupDirectory {
        private final RightsPlan plan;
        private final Map<Long, RightsPlan.Ref> refs;
        private final RightsPlan.Ref locationRef;
        private final BuildingRightsTemplate.Structure structure;
        private RightsPlan.Ref administration;
        private RightsPlan.Ref groupDir;

        GroupDirectory(RightsPlan plan, Map<Long, RightsPlan.Ref> refs, RightsPlan.Ref locationRef, BuildingRightsTemplate.Structure structure) {
            this.plan = plan;
            this.refs = refs;
            this.locationRef = locationRef;
            this.structure = structure;
        }

        RightsPlan.Ref administration() {
            if (administration == null) {
                administration = structure.administration != null ? ref(plan, refs, structure.administration)
                        : plan.create(locationRef, BuildingRightsTemplate.ADMINISTRATION[0], RightsModel.CLASS_ADMINISTRATION_DIRECTORY,
                        BuildingRightsTemplate.localNames(BuildingRightsTemplate.ADMINISTRATION), RightsPlan.Category.DIRECTORY);
            }
            return administration;
        }

        RightsPlan.Ref groupDir() {
            if (groupDir == null) {
                groupDir = structure.groupDir != null ? ref(plan, refs, structure.groupDir)
                        : plan.create(administration(), BuildingRightsTemplate.GROUPS[0], BuildingRightsTemplate.CLASS_GROUP_DIRECTORY,
                        BuildingRightsTemplate.localNames(BuildingRightsTemplate.GROUPS), RightsPlan.Category.DIRECTORY);
            }
            return groupDir;
        }

        /**
         * As {@link SiteSharing}: "Verwalten" owns the administration, the group and user directories and the users.
         */
        void ownAdministration(RightsPlan.Ref manage) {
            if (administration != null || structure.administration != null) ensureRel(plan, administration(), manage, OWNER, RightsPlan.Category.OWNER);
            if (groupDir != null || structure.groupDir != null) ensureRel(plan, groupDir(), manage, OWNER, RightsPlan.Category.OWNER);
            if (structure.userDir != null) {
                ensureRel(plan, ref(plan, refs, structure.userDir), manage, OWNER, RightsPlan.Category.OWNER);
                for (RightsModel.Node user : model.getChildren(structure.userDir.id, RightsModel.CLASS_USER)) {
                    if (!user.isDeleted()) ensureRel(plan, ref(plan, refs, user), manage, OWNER, RightsPlan.Category.OWNER);
                }
            }
            for (SiteSharing.Preset preset : SiteSharing.Preset.GROUP_PRESETS) {
                RightsModel.Node old = sharing.getGroup(preset);
                if (old != null) ensureRel(plan, ref(plan, refs, old), manage, OWNER, RightsPlan.Category.OWNER);
            }
        }
    }

    /* ------------------------------------------------------------------ types */

    /**
     * The areas of a site with the directory classes they own.
     */
    public enum Area {
        ISO("ISO 50001", "ISO 50001", "Action Plan Directory v2", "NonconformityPlan Directory",
                "Index of Legal Provisions Directory", "Document Directory", "Energy Certificate Directory"),
        OPERATIONS("Betrieb", "Operations", "Appointment Directory", "Maintenance Directory", "Alarm Directory"),
        DATA("Daten", "Data", "Data Directory", "Measurement Directory", "Base Data Directory",
                "Reading Round Directory", "Equipment Register"),
        ANALYSIS("Auswertungen", "Analyses", "Analyses Directory", "Dashboard Directory", "Report Directory",
                "View Directory"),
        CONFIG("Konfiguration", "Configuration", "Data Source Directory", "Calculation Directory", "Calendar Directory",
                "Export Directory"),
        FINANCE("Finanzen", "Finance", "Energy Contracting Directory", "Template Calculation Directory",
                "Cost Center Directory"),
        /**
         * Tender point 14 (docs/WRITE-BACK.md section 2): control points ("Steuerungen") that write values to devices.
         * Levels {@link Level#VIEW}, {@link Level#OPERATE}, {@link Level#EDIT}, {@link Level#DELETE}; the old presets
         * do not touch it (operating devices is granted on purpose only), the area setup creates its directory
         * "Steuerungen" below the site when the area group is first needed.
         */
        OPERATION("Bedienung", "Operation", CLASS_CONTROL_POINT_DIRECTORY);

        public final String german;
        public final String english;
        private final List<String> directoryClasses;

        Area(String german, String english, String... directoryClasses) {
            this.german = german;
            this.english = english;
            this.directoryClasses = Collections.unmodifiableList(Arrays.asList(directoryClasses));
        }

        public List<String> getDirectoryClasses() {
            return directoryClasses;
        }

        /**
         * @return the levels a user can have in this area ({@link Level#OPERATE} only in {@link #OPERATION})
         */
        public List<Level> levels() {
            return this == OPERATION ? Arrays.asList(Level.NONE, Level.VIEW, Level.OPERATE, Level.EDIT, Level.DELETE)
                    : Arrays.asList(Level.NONE, Level.VIEW, Level.EDIT, Level.DELETE);
        }

        /**
         * @return whether the old presets ("Ansehen", "Bearbeiten", "Verwalten") set this area
         */
        public boolean coveredByPresets() {
            return this != OPERATION;
        }

        /**
         * @return the area whose directory class this is, or null
         */
        public static Area ofDirectoryClass(String className) {
            for (Area area : values()) if (area.directoryClasses.contains(className)) return area;
            return null;
        }

        /**
         * @return the areas whose level ≥ {@link Level#VIEW} implies {@link Level#VIEW} in this area
         */
        public static Set<Area> implying(Area area) {
            return area == DATA ? EnumSet.of(ANALYSIS, FINANCE) : EnumSet.noneOf(Area.class);
        }
    }

    /**
     * Level of a user in an area = his membership rights in the area group.
     */
    public enum Level {
        NONE(0),
        VIEW(Rights.READ),
        /**
         * "Bedienen" (tender point 14): read and execute, only in {@link Area#OPERATION}; operating a control point
         * needs the execute right on it.
         */
        OPERATE(Rights.READ | Rights.EXECUTE),
        EDIT(Rights.READ | Rights.WRITE | Rights.EXECUTE | Rights.CREATE),
        DELETE(Rights.ALL);

        public final int mask;

        Level(int mask) {
            this.mask = mask;
        }

        /**
         * @return the highest level whose rights are all in the mask, without {@link #OPERATE} (the areas except
         * {@link Area#OPERATION})
         */
        public static Level ofMask(int mask) {
            Level result = NONE;
            for (Level level : values()) {
                if (level != OPERATE && (mask & level.mask) == level.mask) result = level;
            }
            return result;
        }

        /**
         * @return the highest level of the area whose rights are all in the mask
         */
        public static Level ofMask(Area area, int mask) {
            Level result = NONE;
            for (Level level : area.levels()) if ((mask & level.mask) == level.mask) result = level;
            return result;
        }

        /**
         * @return whether a user can have this level in the area
         */
        public boolean validFor(Area area) {
            return area.levels().contains(this);
        }

        public Level max(Level other) {
            return other != null && other.ordinal() > ordinal() ? other : this;
        }
    }

    /**
     * The areas of one user: explicit levels, the levels implied by other areas and "Verwalten".
     */
    public static class UserAreas {
        /**
         * Explicit levels; a missing area is {@link Level#NONE} (or "unchanged" in a plan request).
         */
        public final Map<Area, Level> levels = new EnumMap<>(Area.class);
        /**
         * Areas the user reads only because another area implies it (shown as "inbegriffen").
         */
        public final Set<Area> implied = EnumSet.noneOf(Area.class);
        /**
         * "Verwalten"; null in a plan request keeps it unchanged.
         */
        public Boolean manage;

        public UserAreas level(Area area, Level level) {
            levels.put(area, level);
            return this;
        }

        public UserAreas manage(Boolean manage) {
            this.manage = manage;
            return this;
        }

        /**
         * @return the higher of the explicit and the implied level
         */
        public Level effective(Area area) {
            Level level = levels.getOrDefault(area, Level.NONE);
            return implied.contains(area) ? level.max(Level.VIEW) : level;
        }

        static UserAreas ofPreset(SiteSharing.Preset preset) {
            UserAreas result = new UserAreas();
            Level level = preset == SiteSharing.Preset.VIEW ? Level.VIEW
                    : preset == SiteSharing.Preset.EDIT || preset == SiteSharing.Preset.MANAGE ? Level.EDIT : Level.NONE;
            /* "Bedienung" stays as it is: operating devices is never granted by a preset */
            for (Area area : Area.values()) if (area.coveredByPresets()) result.levels.put(area, level);
            result.manage = preset == SiteSharing.Preset.MANAGE;
            return result;
        }

        void computeImplied() {
            implied.clear();
            for (Area area : Area.values()) {
                for (Area implying : Area.implying(area)) {
                    if (levels.getOrDefault(implying, Level.NONE) != Level.NONE) implied.add(area);
                }
            }
        }

        /**
         * Read back: a plain VIEW that another area implies counts as implied, not as explicit.
         */
        void splitImplied() {
            computeImplied();
            for (Area area : implied) {
                if (levels.get(area) == Level.VIEW) levels.remove(area);
            }
        }

        @Override
        public String toString() {
            return "levels=" + levels + ", implied=" + implied + ", manage=" + manage;
        }
    }
}
