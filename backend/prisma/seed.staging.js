/**
 * HMT Estate — Staging-Only Synthetic Seed Script
 * Strictly refuses to run in production (NODE_ENV === 'production' or APP_ENV === 'production').
 * Populates roles, admin_settings, synthetic QA accounts, and realistic Himmatnagar listings.
 */
const crypto = require('crypto');
const argon2 = require('argon2');
const { PrismaClient } = require('@prisma/client');
const { env } = require('../src/config/env');

if (env.server.isProduction) {
  console.error('ABORTED: seed.staging.js is strictly forbidden when NODE_ENV/APP_ENV is production.');
  process.exit(1);
}

const prisma = new PrismaClient();

function encryptSyntheticPhone(plainPhone) {
  const key = Buffer.from(env.security.phoneAes256Key, 'hex').subarray(0, 32);
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const encrypted = Buffer.concat([cipher.update(plainPhone, 'utf8'), cipher.final()]);
  const tag = cipher.getAuthTag();
  return `${iv.toString('base64')}:${tag.toString('base64')}:${encrypted.toString('base64')}`;
}

async function main() {
  console.log('Seeding HMT Estate STAGING database with synthetic QA data...');

  // 1. Seed canonical RBAC roles
  const roleNames = ['USER', 'OWNER', 'ADMIN'];
  const rolesByName = {};
  for (const name of roleNames) {
    const role = await prisma.role.upsert({
      where: { name },
      update: {},
      create: { name }
    });
    rolesByName[name] = role;
  }

  // 2. Seed baseline admin_settings
  const defaultSettings = [
    { key: 'owner_fee_inr', value: '1500', description: 'Owner property listing fee in INR' },
    { key: 'buyer_unlock_fee_inr', value: '89', description: 'Buyer owner-contact unlock fee in INR' },
    { key: 'listing_validity_days', value: '90', description: 'Standard listing active validity in days' },
    { key: 'testing_bypass_enabled', value: 'false', description: 'Disable bypass by default even in staging' }
  ];
  for (const item of defaultSettings) {
    await prisma.adminSetting.upsert({
      where: { key: item.key },
      update: {},
      create: item
    });
  }

  // 3. Seed synthetic QA accounts (Buyer, Seller, Admin)
  const qaPasswordHash = await argon2.hash(process.env.STAGING_QA_PASSWORD || 'HmtStaging#2026!', {
    type: argon2.argon2id
  });

  const qaUsers = [
    { fullName: 'QA Buyer Himmatnagar', email: 'buyer.qa@staging.hmtestate.local', phone: '+919000000001', role: 'USER' },
    { fullName: 'QA Owner Himmatnagar', email: 'owner.qa@staging.hmtestate.local', phone: '+919000000002', role: 'OWNER' },
    { fullName: 'QA Admin Himmatnagar', email: 'admin.qa@staging.hmtestate.local', phone: '+919000000003', role: 'ADMIN' }
  ];

  const createdUsers = {};
  for (const u of qaUsers) {
    const user = await prisma.user.upsert({
      where: { email: u.email },
      update: {},
      create: {
        fullName: u.fullName,
        email: u.email,
        phoneEncrypted: encryptSyntheticPhone(u.phone),
        passwordHash: qaPasswordHash,
        isEmailVerified: true,
        accountStatus: 'ACTIVE'
      }
    });
    await prisma.userRole.upsert({
      where: { userId_roleId: { userId: user.id, roleId: rolesByName[u.role].id } },
      update: {},
      create: { userId: user.id, roleId: rolesByName[u.role].id }
    });
    createdUsers[u.role] = user;
  }

  // 4. Seed realistic synthetic Himmatnagar properties (including 0-bath Shops, BUY & RENT)
  const existingCount = await prisma.property.count();
  if (existingCount === 0) {
    const syntheticProps = [
      {
        ownerId: createdUsers.OWNER.id,
        ownerName: createdUsers.OWNER.fullName,
        ownerPhone: '',
        ownerEmail: createdUsers.OWNER.email,
        title: 'Synthetic Corner Shop — Sahakari Jin',
        projectTitle: 'Staging Commercial Complex',
        propertyCategory: 'Shops',
        listingType: 'BUY',
        description: 'Synthetic QA test shop with 0 bathrooms for filter & price verification.',
        areaSqFt: 450,
        bedrooms: 0,
        bathrooms: 0,
        floorNumber: 'Ground Floor',
        furnishingStatus: 'Unfurnished',
        parkingAvailable: true,
        priceInLakhs: 32.5,
        locality: 'Sahakari Jin',
        fullAddress: 'Plot 12, Sahakari Jin Road, Himmatnagar',
        pinCode: '383001',
        moderationStatus: 'ACTIVE',
        isVerified: true,
        isFeatured: true
      },
      {
        ownerId: createdUsers.OWNER.id,
        ownerName: createdUsers.OWNER.fullName,
        ownerPhone: '',
        ownerEmail: createdUsers.OWNER.email,
        title: 'Synthetic 3 BHK Bungalow — Mahavirnagar',
        projectTitle: 'Staging Greens Enclave',
        propertyCategory: 'Residential homes',
        listingType: 'BUY',
        description: 'Synthetic QA residential home for multi-facet search testing.',
        areaSqFt: 1850,
        bedrooms: 3,
        bathrooms: 3,
        floorNumber: 'G+1',
        furnishingStatus: 'Semi-Furnished',
        parkingAvailable: true,
        priceInLakhs: 78.0,
        locality: 'Mahavirnagar',
        fullAddress: 'Sector 4, Mahavirnagar, Himmatnagar',
        pinCode: '383001',
        moderationStatus: 'ACTIVE',
        isVerified: true,
        isFeatured: false
      },
      {
        ownerId: createdUsers.OWNER.id,
        ownerName: createdUsers.OWNER.fullName,
        ownerPhone: '',
        ownerEmail: createdUsers.OWNER.email,
        title: 'Synthetic 2 BHK Flat — Motipura',
        projectTitle: 'Staging Residency',
        propertyCategory: 'Apartments and flats',
        listingType: 'RENT',
        description: 'Synthetic QA rental flat for budget range & RENT mode tests.',
        areaSqFt: 1120,
        bedrooms: 2,
        bathrooms: 2,
        floorNumber: '3rd Floor',
        furnishingStatus: 'Fully Furnished',
        parkingAvailable: true,
        priceInLakhs: 0.14,
        securityDepositLakhs: 0.28,
        locality: 'Motipura',
        fullAddress: 'Near Motipura Circle, Himmatnagar',
        pinCode: '383001',
        moderationStatus: 'ACTIVE',
        isVerified: true,
        isFeatured: false
      },
      {
        ownerId: createdUsers.OWNER.id,
        ownerName: createdUsers.OWNER.fullName,
        ownerPhone: '',
        ownerEmail: createdUsers.OWNER.email,
        title: 'Synthetic Pending Moderation Plot — Vijapur Road',
        projectTitle: 'Staging NA Plots',
        propertyCategory: 'Plots and land',
        listingType: 'BUY',
        description: 'Synthetic pending listing for Admin approve/reject QA tests.',
        areaSqFt: 2400,
        bedrooms: 0,
        bathrooms: 0,
        floorNumber: 'Plot',
        furnishingStatus: 'Unfurnished',
        parkingAvailable: false,
        priceInLakhs: 45.0,
        locality: 'Vijapur Road',
        fullAddress: 'Vijapur Highway Touch, Himmatnagar',
        pinCode: '383001',
        moderationStatus: 'PENDING_APPROVAL',
        isVerified: false,
        isFeatured: false
      }
    ];
    await prisma.property.createMany({ data: syntheticProps });
    console.log(`Inserted ${syntheticProps.length} synthetic Himmatnagar staging listings.`);
  }

  console.log('Staging seed complete.');
}

main()
  .catch((err) => {
    console.error('Staging seed failed:', err.message);
    process.exit(1);
  })
  .finally(async () => {
    await prisma.$disconnect();
  });
