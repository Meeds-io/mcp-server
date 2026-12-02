/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package io.meeds.mcp.server.tool.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Predicate;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.apache.commons.lang3.math.NumberUtils;

import org.exoplatform.commons.utils.CommonsUtils;
import org.exoplatform.portal.config.UserACL;
import org.exoplatform.portal.config.UserPortalConfigService;
import org.exoplatform.social.core.identity.model.Identity;
import org.exoplatform.social.core.identity.model.Profile;
import org.exoplatform.social.core.manager.IdentityManager;
import org.exoplatform.social.core.profileproperty.ProfilePropertyService;
import org.exoplatform.social.core.profileproperty.model.ProfilePropertySetting;

import io.meeds.mcp.server.tool.model.ExperienceModel;
import io.meeds.mcp.server.tool.model.UserModel;
import io.meeds.mcp.server.tool.model.ViewablePage;
import io.meeds.social.translation.service.TranslationService;
import io.meeds.social.user.plugin.UserAclPlugin;

public class UserToolUtils {

  /**
   * The most VIEW checks one page of users runs: past them, the page ends
   * with the users found so far and the position the next page resumes at.
   */
  public static final int                  MAX_CHECKS_PER_PAGE          = 1000;

  /** The one answer a guest gets for a user that does not exist, is disabled or is refused. */
  public static final String               USER_ACCESS_DENIED           =
                                                          "User '%s' isn't accessible by the current user: neither their details nor their profile page can be viewed.";

  private static final String              PROFILE_PROPERTY_FIELD_NAME  = "optionValue";

  private static final String              PROFILE_PROPERTY_OBJECT_TYPE = "propertySettingOption";

  private static final Map<String, String> DEFAULT_SITE_BY_USER         = new ConcurrentHashMap<>();

  private UserToolUtils() {
    // Utils
  }

  public static UserModel toUserModel(IdentityManager identityManager, // NOSONAR
                                      ProfilePropertyService profilePropertyService,
                                      UserACL userAcl,
                                      TranslationService translationService,
                                      UserPortalConfigService portalConfigService,
                                      String username,
                                      String viewerUsername,
                                      Locale userLocale,
                                      boolean includeDisabled) {
    if (StringUtils.isBlank(username)) {
      throw new IllegalArgumentException("Parameter 'username' is mandatory");
    }
    Identity userIdentity = identityManager.getOrCreateUserIdentity(username);
    if (userIdentity == null || (!includeDisabled && !userIdentity.isEnable())) {
      return null;
    } else {
      Profile profile = userIdentity.getProfile();
      UserModel userModel = new UserModel();
      userModel.setUsername(username);
      userModel.setLoginId(username);
      String currentDomain = CommonsUtils.getCurrentDomain();
      userModel.setAvatarUrl("%s%s".formatted(currentDomain, profile.getAvatarUrl()));
      userModel.setBannerUrl("%s%s".formatted(currentDomain, profile.getBannerUrl()));
      userModel.setProfilePageUrl("%s/portal/%s/profile/%s".formatted(currentDomain,
                                                                      getDefaultSite(portalConfigService, viewerUsername),
                                                                      username));

      org.exoplatform.services.security.Identity viewerUserAclIdentity = userAcl.getUserIdentity(viewerUsername);
      boolean isAdmin = userAcl.isAdministrator(viewerUserAclIdentity);
      boolean isCurrentUser = Strings.CS.equals(viewerUsername, profile.getIdentity().getRemoteId());
      boolean canViewProperties = isAdmin || isCurrentUser;
      // The fields the owner hid matter only to a viewer who is neither the owner
      // nor an administrator, as on the profile page
      List<Long> hiddenPropertyIds = canViewProperties ? Collections.emptyList()
                                                       : profilePropertyService.getHiddenProfilePropertyIds(userIdentity.getIdentityId());
      if (canViewProperties || isAboutMeVisible(profilePropertyService, hiddenPropertyIds)) {
        userModel.setAboutMe((String) profile.getProperty(Profile.ABOUT_ME));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.FIRST_NAME, hiddenPropertyIds)) {
        userModel.setFirstName((String) profile.getProperty(Profile.FIRST_NAME));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.LAST_NAME, hiddenPropertyIds)) {
        userModel.setLastName((String) profile.getProperty(Profile.LAST_NAME));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.FULL_NAME, hiddenPropertyIds)) {
        userModel.setDisplayName(profile.getFullName());
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.COUNTRY, hiddenPropertyIds)) {
        userModel.setCountry((String) profile.getProperty(Profile.COUNTRY));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.CITY, hiddenPropertyIds)) {
        userModel.setCity((String) profile.getProperty(Profile.CITY));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.COMPANY, hiddenPropertyIds)) {
        userModel.setCompany((String) profile.getProperty(Profile.COMPANY));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.DEPARTMENT, hiddenPropertyIds)) {
        userModel.setDepartment((String) profile.getProperty(Profile.DEPARTMENT));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.TEAM, hiddenPropertyIds)) {
        userModel.setTeam((String) profile.getProperty(Profile.TEAM));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.POSITION, hiddenPropertyIds)) {
        userModel.setPosition(getProfilePropertyValue(profilePropertyService,
                                                      translationService,
                                                      profile,
                                                      "position",
                                                      userLocale));
      }
      if (canViewProperties || isProfilePropertyVisible(profilePropertyService, Profile.EXPERIENCES, hiddenPropertyIds)) {
        userModel.setExperiences(buildExperiences(profile));
      }
      if (profile.getProperty(Profile.EXTERNAL) != null
          && profile.getProperty(Profile.EXTERNAL).equals("true")) {
        userModel.setGuest(true);
      } else {
        userModel.setInternal(true);
      }
      return userModel;
    }
  }

  /**
   * Returns the test a username listed to the caller must pass: for a guest
   * caller ({@link UserAclPlugin#isGuest}), the user must be one social's user
   * ACL plugin grants them with VIEW, as the profile page decides it; for any
   * other caller, every user passes. Each VIEW check the test runs is counted
   * in {@code checks}: none for a caller who is not a guest.
   *
   * @param userAcl the portal ACL service
   * @param viewer  the caller's security identity
   * @param checks  the count of the checks a page ran
   * @return the test, on a username
   */
  public static Predicate<String> viewableBy(UserACL userAcl,
                                             org.exoplatform.services.security.Identity viewer,
                                             AtomicInteger checks) {
    if (!UserAclPlugin.isGuest(viewer)) {
      return username -> true;
    }
    return username -> {
      if (username == null) {
        return false;
      }
      checks.incrementAndGet();
      return userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE, username, viewer);
    };
  }

  /**
   * Returns a page of the items whose user passes {@code viewable}, read from
   * a position of the list, in their order, and the position the next page
   * starts at. The page ends when it holds {@code limit} items, when the list
   * ends, or when the page ran {@value #MAX_CHECKS_PER_PAGE} checks, counted
   * by {@code viewable} in {@code checks}: the item being decided is always
   * decided, so each page moves forward by one item at least. An item with no
   * username is passed over. The positions count every item of the list, so a
   * next page started at the returned position neither skips nor repeats one,
   * as long as the list does not change between the two pages. A page ended
   * by its checks returns its position without reading further, so the next
   * page may find the list ended.
   *
   * @param <T>      the type of the items
   * @param items    the items, from {@code position} on, read only as far as
   *                   the page needs
   * @param position the position in the list of the first item
   * @param username the username of an item
   * @param viewable the test an item's user must pass, which counts its
   *                   checks in {@code checks}
   * @param checks   the count of the checks the page ran
   * @param limit    the most items to return
   * @return the page, and the position the next page starts at, null when the
   *         list has ended
   */
  public static <T> ViewablePage<T> viewablePage(Iterator<T> items,
                                                 int position,
                                                 Function<T, String> username,
                                                 Predicate<String> viewable,
                                                 AtomicInteger checks,
                                                 int limit) {
    List<T> page = new ArrayList<>();
    int next = position;
    while (page.size() < limit) {
      if (checks.get() >= MAX_CHECKS_PER_PAGE) {
        return new ViewablePage<>(page, next);
      } else if (!items.hasNext()) {
        return new ViewablePage<>(page, null);
      }
      T item = items.next();
      next++;
      String itemUsername = item == null ? null : username.apply(item);
      if (itemUsername != null && viewable.test(itemUsername)) {
        page.add(item);
      }
    }
    return new ViewablePage<>(page, items.hasNext() ? next : null);
  }

  /**
   * Returns the test of a user every reader may view: a reader of the space
   * is passed as is, since every member of a space may view every other one
   * (social's user ACL plugin grants VIEW to a viewer who shares a space group
   * with the user); any other user must be one social's user ACL plugin
   * grants with VIEW to each reader, the readers' identities read once per
   * answer and the test stopping at the first reader refused. A user who is
   * not a member, only on the invited and pending lists, costs one VIEW check
   * per reader when kept, each counted in {@code checks}: a page ends once it
   * ran {@link #MAX_CHECKS_PER_PAGE} checks, the user being
   * decided always decided, so it runs at most that many checks plus the
   * number of readers.
   *
   * @param userAcl the portal ACL service
   * @param readers the usernames of the members of the space the answer is
   *                  read in
   * @param checks  the count of the checks the page ran
   * @return the test, on a username
   */
  public static Predicate<String> viewableByEveryReader(UserACL userAcl, String[] readers, AtomicInteger checks) {
    if (ArrayUtils.isEmpty(readers)) {
      return username -> false;
    }
    Set<String> readerSet = new LinkedHashSet<>(Arrays.asList(readers));
    Map<String, Optional<org.exoplatform.services.security.Identity>> readerIdentities = new HashMap<>();
    return username -> username != null
        && (readerSet.contains(username)
            || readerSet.stream()
                        .allMatch(reader -> readerIdentities.computeIfAbsent(reader,
                                                                             r -> Optional.ofNullable(userAcl.getUserIdentity(r)))
                                                            .map(identity -> {
                                                              checks.incrementAndGet();
                                                              return userAcl.hasAccessPermission(UserAclPlugin.OBJECT_TYPE,
                                                                                                 username,
                                                                                                 identity);
                                                            })
                                                            .orElse(false)));
  }
  public static List<Identity> getUserIdentities(IdentityManager identityManager, List<String> usersToInvite) {
    if (CollectionUtils.isEmpty(usersToInvite)) {
      return Collections.emptyList();
    } else {
      return usersToInvite.stream()
                          .map(u -> u.startsWith("@") ? u.substring(1) : u)
                          .map(identityManager::getOrCreateUserIdentity)
                          .filter(Objects::nonNull)
                          .toList();
    }
  }

  public static String getDefaultSite(UserPortalConfigService portalConfigService, String username) {
    return DEFAULT_SITE_BY_USER.computeIfAbsent(username, k -> portalConfigService.getDefaultSite(username).getName());
  }

  /**
   * Converts the raw {@code Profile.EXPERIENCES} property (a
   * {@code List<Map<String, Object>>} where dates are stored as ISO-8601
   * strings, {@code id} as the DB sequence id in String form and
   * {@code isCurrent} as a derived Boolean) into a list of
   * {@link ExperienceModel}.
   */
  @SuppressWarnings("unchecked")
  public static List<ExperienceModel> buildExperiences(Profile profile) {
    Object raw = profile.getProperty(Profile.EXPERIENCES);
    if (!(raw instanceof List<?> experiences) || experiences.isEmpty()) {
      return Collections.emptyList();
    }
    List<ExperienceModel> models = new ArrayList<>();
    for (Object item : experiences) {
      if (item instanceof Map<?, ?> experience) {
        Map<String, Object> map = (Map<String, Object>) experience;
        Object isCurrent = map.get(Profile.EXPERIENCES_IS_CURRENT);
        models.add(new ExperienceModel(asString(map.get(Profile.EXPERIENCES_ID)),
                                       asString(map.get(Profile.EXPERIENCES_COMPANY)),
                                       asString(map.get(Profile.EXPERIENCES_POSITION)),
                                       asString(map.get(Profile.EXPERIENCES_SKILLS)),
                                       asString(map.get(Profile.EXPERIENCES_START_DATE)),
                                       asString(map.get(Profile.EXPERIENCES_END_DATE)),
                                       isCurrent instanceof Boolean b ? b : Boolean.parseBoolean(asString(isCurrent)),
                                       asString(map.get(Profile.EXPERIENCES_DESCRIPTION))));
      }
    }
    return models;
  }

  private static String asString(Object value) {
    return value == null ? null : String.valueOf(value);
  }

  /**
   * Whether a viewer who is neither the owner of the profile nor an
   * administrator may read a profile property: its owner did not hide it, as on
   * the profile page, and its setting is visible on the platform or cannot be
   * hidden. A property with no setting is not readable.
   *
   * @param  profilePropertyService the profile property service
   * @param  propertyName           the property name
   * @param  hiddenPropertyIds      the ids of the settings the owner hid
   * @return                        true when the property may be returned
   */
  private static boolean isProfilePropertyVisible(ProfilePropertyService profilePropertyService,
                                                  String propertyName,
                                                  List<Long> hiddenPropertyIds) {
    ProfilePropertySetting profilePropertySetting = profilePropertyService.getProfileSettingByName(propertyName);
    return profilePropertySetting != null
           && (profilePropertySetting.isVisible()
               || !profilePropertyService.isPropertySettingHiddenable(profilePropertySetting.getId()))
           && !hiddenPropertyIds.contains(profilePropertySetting.getId());
  }

  /**
   * "About me" has no profile property setting in a default deployment, and the
   * profile page shows it to every viewer then: the rule of
   * {@link #isProfilePropertyVisible} applies to it where a setting exists.
   *
   * @param  profilePropertyService the profile property service
   * @param  hiddenPropertyIds      the ids of the settings the owner hid
   * @return                        true when "about me" may be returned
   */
  private static boolean isAboutMeVisible(ProfilePropertyService profilePropertyService, List<Long> hiddenPropertyIds) {
    return profilePropertyService.getProfileSettingByName(Profile.ABOUT_ME) == null
           || isProfilePropertyVisible(profilePropertyService, Profile.ABOUT_ME, hiddenPropertyIds);
  }

  private static String getProfilePropertyValue(ProfilePropertyService profilePropertyService,
                                                TranslationService translationService,
                                                Profile profile,
                                                String propertyName,
                                                Locale userLocale) {
    ProfilePropertySetting propertySetting = profilePropertyService.getProfileSettingByName(propertyName);
    String profilePropertyValue = (String) profile.getProperty(propertyName);
    return propertySetting != null && propertySetting.isDropdownList()
           && NumberUtils.isCreatable(profilePropertyValue) ?
                                                            translationService.getTranslationLabelOrDefault(PROFILE_PROPERTY_OBJECT_TYPE,
                                                                                                            Long.parseLong(profilePropertyValue),
                                                                                                            PROFILE_PROPERTY_FIELD_NAME,
                                                                                                            userLocale) :
                                                            profilePropertyValue;
  }

}
